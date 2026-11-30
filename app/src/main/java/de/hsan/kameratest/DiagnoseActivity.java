package de.hsan.kameratest;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Build;
import android.os.Bundle;
import android.util.Size;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.util.Arrays;

/**
 * Zeigt alle Kameras, die das Radio meldet, und erlaubt es,
 * jede einzeln (Camera2 und alte Camera-API) als Vorschau zu öffnen.
 */
public class DiagnoseActivity extends Activity {

    private LinearLayout root;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(18, 18, 24));
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int p = dp(16);
        root.setPadding(p, p, p, p);
        scroll.addView(root);
        setContentView(scroll);

        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.CAMERA}, 1);
        } else {
            buildUi();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        buildUi();
    }

    private void buildUi() {
        root.removeAllViews();
        title("Kamera Test");
        text("Android " + Build.VERSION.RELEASE + " (API " + Build.VERSION.SDK_INT + ")  ·  "
                + Build.MANUFACTURER + " " + Build.MODEL + "  ·  " + Build.HARDWARE);

        boolean perm = Build.VERSION.SDK_INT < 23
                || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
        if (!perm) {
            text("⚠ Kamera-Berechtigung fehlt – bitte in den App-Einstellungen erlauben.");
        }

        // --- Camera2 ---
        header("1) Camera2-Kameras");
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            if (ids.length == 0) text("Keine Camera2-Kameras gemeldet.");
            for (final String id : ids) {
                StringBuilder sb = new StringBuilder("ID " + id);
                try {
                    CameraCharacteristics cc = cm.getCameraCharacteristics(id);
                    Integer facing = cc.get(CameraCharacteristics.LENS_FACING);
                    sb.append("  ·  ").append(facingName(facing));
                    Integer level = cc.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL);
                    sb.append("  ·  Level ").append(level);
                    StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                    if (map != null) {
                        Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
                        if (sizes != null) sb.append("\nAuflösungen: ").append(Arrays.toString(sizes));
                    }
                } catch (Throwable t) {
                    sb.append("  ·  Fehler: ").append(t.getMessage());
                }
                text(sb.toString());
                button("Camera2 ID " + id + " öffnen", new View.OnClickListener() {
                    @Override public void onClick(View v) { open("camera2", id); }
                });
            }
        } catch (Throwable t) {
            text("Camera2 nicht verfügbar: " + t);
        }

        // --- Alte Camera-API ---
        header("2) Alte Camera-API");
        int n = 0;
        try {
            n = android.hardware.Camera.getNumberOfCameras();
        } catch (Throwable t) {
            text("Fehler: " + t);
        }
        text("Gemeldete Anzahl: " + n);
        // Manche Radios melden die Rückfahrkamera nicht, sie lässt sich aber trotzdem öffnen.
        int max = Math.max(n, 4);
        for (int i = 0; i < max; i++) {
            final String idx = String.valueOf(i);
            String label = "Alte API Index " + i + " öffnen" + (i >= n ? " (nicht gemeldet, Versuch)" : "");
            button(label, new View.OnClickListener() {
                @Override public void onClick(View v) { open("legacy", idx); }
            });
        }

        // --- Video-Geräte ---
        header("3) Video-Geräte im System");
        StringBuilder dev = new StringBuilder();
        File[] files = new File("/dev").listFiles();
        if (files != null) {
            for (File f : files) {
                String name = f.getName();
                if (name.startsWith("video") || name.startsWith("v4l") || name.contains("cvbs")
                        || name.contains("ahd") || name.contains("tvd") || name.contains("camera")) {
                    dev.append("/dev/").append(name)
                            .append(f.canRead() ? "  (lesbar)" : "  (gesperrt)").append('\n');
                }
            }
        }
        text(dev.length() == 0 ? "Keine gefunden bzw. nicht sichtbar." : dev.toString().trim());

        header("So testen");
        text("Leg den Rückwärtsgang NICHT ein, sonst übernimmt das Radio selbst die Kamera. "
                + "Tippe nacheinander jede Schaltfläche an. Mach ein Foto vom Bildschirm, "
                + "wenn das Rückfahrbild erscheint – und auch von dieser Liste.");
    }

    private void open(String mode, String id) {
        Intent i = new Intent(this, PreviewActivity.class);
        i.putExtra("mode", mode);
        i.putExtra("id", id);
        startActivity(i);
    }

    private static String facingName(Integer f) {
        if (f == null) return "Richtung ?";
        switch (f) {
            case CameraCharacteristics.LENS_FACING_FRONT: return "vorne";
            case CameraCharacteristics.LENS_FACING_BACK: return "hinten";
            case 2: return "extern";
            default: return "Richtung " + f;
        }
    }

    private void title(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(28);
        t.setTextColor(Color.WHITE);
        root.addView(t);
    }

    private void header(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(22);
        t.setTextColor(Color.rgb(120, 190, 255));
        t.setPadding(0, dp(20), 0, dp(6));
        root.addView(t);
    }

    private void text(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(16);
        t.setTextColor(Color.rgb(220, 220, 230));
        t.setPadding(0, dp(4), 0, dp(4));
        t.setTextIsSelectable(true);
        root.addView(t);
    }

    private void button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextSize(18);
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(64));
        lp.topMargin = dp(6);
        root.addView(b, lp);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
