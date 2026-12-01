package de.hsan.kameratest;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraManager;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.net.Uri;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Rückfahrkamera: links 3D-Swift, rechts großes, verbessertes Kamerabild mit Hilfslinien. */
public class MainActivity extends Activity implements CameraRenderer.Callback {

    /** Für den Wächter: ist unsere App gerade vorne? */
    static volatile boolean foreground;
    static volatile long lastPauseAt;

    private static final String[] COLOR_NAMES = {"Burgund (dein Swift)", "Schwarz", "Weiß", "Silber", "Rot", "Blau"};
    private static final float[][] COLORS = {
            {0.29f, 0.10f, 0.13f}, {0.04f, 0.04f, 0.05f}, {0.86f, 0.87f, 0.88f},
            {0.55f, 0.57f, 0.60f}, {0.62f, 0.04f, 0.05f}, {0.08f, 0.18f, 0.48f}};

    private SharedPreferences prefs;
    private GLSurfaceView camView, carView;
    private CameraRenderer camRenderer;
    private CarRenderer carRenderer;
    private GuideView guides;
    private TextView status;
    private CameraController controller;
    private SurfaceTexture pendingSt;
    private boolean resumed;
    private final Handler handler = new Handler();
    private final Runnable hideStatus = new Runnable() {
        @Override public void run() { status.setVisibility(View.GONE); }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        prefs = getSharedPreferences("rueckcam", MODE_PRIVATE);
        controller = new CameraController(this);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setBackgroundColor(Color.BLACK);

        // Links: 3D-Auto
        carView = new GLSurfaceView(this);
        carView.setEGLContextClientVersion(2);
        carView.setEGLConfigChooser(8, 8, 8, 8, 16, 0);
        carRenderer = new CarRenderer();
        carView.setRenderer(carRenderer);
        carView.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        carView.setOnTouchListener(new View.OnTouchListener() {
            float lx, ly;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { lx = e.getX(); ly = e.getY(); return true; }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    carRenderer.yaw -= (e.getX() - lx) * 0.4f;
                    carRenderer.pitch = Math.max(5f, Math.min(80f, carRenderer.pitch + (e.getY() - ly) * 0.25f));
                    lx = e.getX(); ly = e.getY();
                    carView.requestRender();
                    return true;
                }
                if (e.getAction() == MotionEvent.ACTION_UP) {
                    prefs.edit().putFloat("yaw", carRenderer.yaw).putFloat("pitch", carRenderer.pitch).apply();
                }
                return true;
            }
        });
        row.addView(carView, new LinearLayout.LayoutParams(0, -1, 30));

        // Rechts: Kamera + Hilfslinien + Status + Einstellungen
        FrameLayout right = new FrameLayout(this);
        camView = new GLSurfaceView(this);
        camView.setEGLContextClientVersion(2);
        camRenderer = new CameraRenderer(camView, this);
        camView.setRenderer(camRenderer);
        camView.setRenderMode(GLSurfaceView.RENDERMODE_WHEN_DIRTY);
        right.addView(camView, new FrameLayout.LayoutParams(-1, -1));

        guides = new GuideView(this);
        right.addView(guides, new FrameLayout.LayoutParams(-1, -1));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(18);
        status.setBackgroundColor(0xAA000000);
        status.setPadding(dp(12), dp(6), dp(12), dp(6));
        right.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.START));

        ImageButton gear = new ImageButton(this);
        gear.setImageResource(android.R.drawable.ic_menu_preferences);
        gear.setBackgroundColor(0x66000000);
        FrameLayout.LayoutParams glp = new FrameLayout.LayoutParams(dp(64), dp(64), Gravity.TOP | Gravity.END);
        glp.setMargins(0, dp(10), dp(10), 0);
        right.addView(gear, glp);
        gear.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showSettings(); }
        });
        row.addView(right, new LinearLayout.LayoutParams(0, -1, 70));

        setContentView(row);
        applyPrefs();

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        }
        askOverlayIfNeeded();
    }

    /** Ohne "Über anderen Apps einblenden" darf Android 10 die App nicht aus dem Hintergrund öffnen. */
    private void askOverlayIfNeeded() {
        if (Build.VERSION.SDK_INT < 23 || !prefs.getBoolean("autoOpen", true)) return;
        if (Settings.canDrawOverlays(this)) return;
        if (prefs.getBoolean("overlayAsked", false)) return;
        prefs.edit().putBoolean("overlayAsked", true).apply();
        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)
                .setTitle("Beim Rückwärtsgang öffnen")
                .setMessage("Damit die App beim Rückwärtsgang automatisch erscheint, erlaube bitte "
                        + "„Über anderen Apps einblenden“ für Rückfahrkamera.")
                .setPositiveButton("Erlauben", new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        try {
                            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:" + getPackageName())));
                        } catch (Throwable t) {
                            showStatus("Einstellung nicht gefunden – bitte manuell unter Apps erlauben", false);
                        }
                    }
                })
                .setNegativeButton("Später", null)
                .show();
    }

    private void applyPrefs() {
        camRenderer.mirror = prefs.getBoolean("mirror", false);
        camRenderer.fill = prefs.getBoolean("fill", true);
        camRenderer.enhance = prefs.getInt("enhance", 60) / 100f;
        camRenderer.zoom = 1f + prefs.getInt("zoom", 0) / 100f;
        guides.setVisibility(prefs.getBoolean("guides", true) ? View.VISIBLE : View.GONE);
        guides.width = 0.4f + prefs.getInt("gWidth", 50) / 100f * 0.6f;
        guides.offset = (prefs.getInt("gOff", 50) - 50) / 250f;
        guides.shift = (prefs.getInt("gShift", 50) - 50) / 250f;
        guides.invalidate();
        int ci = Math.min(COLORS.length - 1, prefs.getInt("color", 0));
        carRenderer.bodyColor = COLORS[ci];
        carRenderer.yaw = prefs.getFloat("yaw", 35f);
        carRenderer.pitch = prefs.getFloat("pitch", 24f);
        carView.requestRender();
        if (prefs.getBoolean("autoOpen", true)) ReverseWatchService.start(this);
        else stopService(new Intent(this, ReverseWatchService.class));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        startCameraIfReady();
    }

    @Override
    protected void onResume() {
        super.onResume();
        resumed = true;
        foreground = true;
        hideSystemUi();
        carView.onResume();
        camView.onResume();
        carView.requestRender();
    }

    @Override
    protected void onPause() {
        super.onPause();
        resumed = false;
        foreground = false;
        lastPauseAt = SystemClock.elapsedRealtime();
        controller.stop();
        pendingSt = null;
        camView.onPause();
        carView.onPause();
    }

    @Override
    public void onSurfaceTextureReady(SurfaceTexture st) {
        pendingSt = st;
        startCameraIfReady();
    }

    private void startCameraIfReady() {
        if (!resumed || pendingSt == null) return;
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            showStatus("Kamera-Berechtigung fehlt", false);
            return;
        }
        String cam = prefs.getString("cam", "auto");
        controller.start(pendingSt, "auto".equals(cam) ? null : cam,
                new CameraController.FrameSource() {
                    @Override public long frames() { return camRenderer.frames(); }
                },
                new CameraController.Listener() {
                    @Override public void onStatus(String text) {
                        showStatus(text, text.startsWith("Kamera ") && text.contains("·"));
                    }
                    @Override public void onCameraReady(String id, Size size) {
                        camRenderer.camW = size.getWidth();
                        camRenderer.camH = size.getHeight();
                        prefs.edit().putString("lastCam", id).apply();
                    }
                });
    }

    private void showStatus(String text, boolean autoHide) {
        status.setText(text);
        status.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideStatus);
        if (autoHide) handler.postDelayed(hideStatus, 4000);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    // ---------------- Einstellungen ----------------

    private void showSettings() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(10), dp(20), dp(10));
        scroll.addView(box);

        // Kamera-Auswahl
        label(box, "Kamera");
        final List<String> ids = new ArrayList<>();
        final List<String> names = new ArrayList<>();
        ids.add("auto");
        names.add("Automatisch (prüft selbst)");
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            for (String id : cm.getCameraIdList()) { ids.add(id); names.add("Kamera " + id); }
        } catch (Throwable ignored) { }
        final Spinner spinner = new Spinner(this);
        spinner.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names));
        spinner.setSelection(Math.max(0, ids.indexOf(prefs.getString("cam", "auto"))));
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) {
                String sel = ids.get(pos);
                if (!sel.equals(prefs.getString("cam", "auto"))) {
                    prefs.edit().putString("cam", sel).apply();
                    controller.stop();
                    startCameraIfReady();
                }
            }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        box.addView(spinner);

        toggle(box, "Beim Rückwärtsgang automatisch öffnen", "autoOpen", true);
        toggle(box, "Bild spiegeln", "mirror", false);
        toggle(box, "Bild ganz füllen (aus = ganzes Bild mit Rand)", "fill", true);
        slider(box, "Bildverbesserung (Helligkeit, Kontrast, Schärfe)", "enhance", 60);
        slider(box, "Zoom", "zoom", 0);

        toggle(box, "Hilfslinien", "guides", true);
        slider(box, "Hilfslinien: Breite", "gWidth", 50);
        slider(box, "Hilfslinien: höher / tiefer", "gOff", 50);
        slider(box, "Hilfslinien: links / rechts", "gShift", 50);

        label(box, "Autofarbe");
        LinearLayout colors = new LinearLayout(this);
        colors.setOrientation(LinearLayout.VERTICAL);
        for (int i = 0; i < COLOR_NAMES.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setAllCaps(false);
            b.setText(COLOR_NAMES[i]);
            float[] c = COLORS[i];
            b.setTextColor(c[0] + c[1] + c[2] > 1.5f ? Color.BLACK : Color.WHITE);
            b.setBackgroundColor(Color.rgb((int) (c[0] * 255), (int) (c[1] * 255), (int) (c[2] * 255)));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.edit().putInt("color", idx).apply();
                    applyPrefs();
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(52));
            lp.topMargin = dp(6);
            colors.addView(b, lp);
        }
        box.addView(colors);

        Button diag = new Button(this);
        diag.setAllCaps(false);
        diag.setText("Kamera-Diagnose öffnen");
        diag.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { startActivity(new Intent(MainActivity.this, DiagnoseActivity.class)); }
        });
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, -2);
        dlp.topMargin = dp(18);
        box.addView(diag, dlp);

        new AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_NoActionBar)
                .setTitle("Einstellungen")
                .setView(scroll)
                .setPositiveButton("Fertig", null)
                .show();
    }

    private void label(LinearLayout box, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(17);
        t.setTextColor(Color.rgb(120, 190, 255));
        t.setPadding(0, dp(14), 0, dp(4));
        box.addView(t);
    }

    private void toggle(LinearLayout box, String text, final String key, boolean def) {
        Switch s = new Switch(this);
        s.setText(text);
        s.setTextSize(17);
        s.setPadding(0, dp(12), 0, dp(4));
        s.setChecked(prefs.getBoolean(key, def));
        s.setOnCheckedChangeListener(new CompoundButton.OnCheckedChangeListener() {
            @Override public void onCheckedChanged(CompoundButton b, boolean on) {
                prefs.edit().putBoolean(key, on).apply();
                applyPrefs();
            }
        });
        box.addView(s);
    }

    private void slider(LinearLayout box, String text, final String key, int def) {
        label(box, text);
        SeekBar sb = new SeekBar(this);
        sb.setMax(100);
        sb.setProgress(prefs.getInt(key, def));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int v, boolean fromUser) {
                if (!fromUser) return;
                prefs.edit().putInt(key, v).apply();
                applyPrefs();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        box.addView(sb, new LinearLayout.LayoutParams(-1, dp(48)));
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
