package de.hsan.kameratest;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.Collections;

/** Vollbild-Vorschau einer einzelnen Kamera. Antippen = zurück. */
public class PreviewActivity extends Activity implements TextureView.SurfaceTextureListener {

    private TextureView texture;
    private TextView status;
    private String mode;
    private String id;

    private HandlerThread thread;
    private Handler handler;
    private CameraDevice device;
    private CameraCaptureSession session;
    private Camera legacy;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                | WindowManager.LayoutParams.FLAG_FULLSCREEN);

        mode = getIntent().getStringExtra("mode");
        id = getIntent().getStringExtra("id");

        FrameLayout frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.BLACK);
        texture = new TextureView(this);
        texture.setSurfaceTextureListener(this);
        frame.addView(texture, new FrameLayout.LayoutParams(-1, -1));

        status = new TextView(this);
        status.setTextColor(Color.WHITE);
        status.setTextSize(18);
        status.setBackgroundColor(0x99000000);
        status.setPadding(24, 12, 24, 12);
        frame.addView(status, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START));
        setStatus(("camera2".equals(mode) ? "Camera2 ID " : "Alte API Index ") + id + " – öffne …");

        frame.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        setContentView(frame);

        thread = new HandlerThread("cam");
        thread.start();
        handler = new Handler(thread.getLooper());
    }

    private void setStatus(final String s) {
        runOnUiThread(new Runnable() {
            @Override public void run() { status.setText(s + "\n(Antippen = zurück)"); }
        });
    }

    @Override
    public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        if ("camera2".equals(mode)) openCamera2(st);
        else openLegacy(st);
    }

    @SuppressLint("MissingPermission")
    private void openCamera2(final SurfaceTexture st) {
        try {
            CameraManager cm = (CameraManager) getSystemService(Context.CAMERA_SERVICE);
            Size size = new Size(1280, 720);
            CameraCharacteristics cc = cm.getCameraCharacteristics(id);
            StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map != null) {
                Size[] sizes = map.getOutputSizes(SurfaceTexture.class);
                if (sizes != null && sizes.length > 0) {
                    Size best = sizes[0];
                    for (Size s : sizes) {
                        long a = (long) s.getWidth() * s.getHeight();
                        long b = (long) best.getWidth() * best.getHeight();
                        boolean fits = s.getWidth() <= 1920 && s.getHeight() <= 1080;
                        boolean bestFits = best.getWidth() <= 1920 && best.getHeight() <= 1080;
                        if ((fits && !bestFits) || (fits == bestFits && a > b)) best = s;
                    }
                    size = best;
                }
            }
            final Size use = size;
            st.setDefaultBufferSize(use.getWidth(), use.getHeight());

            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice cam) {
                    device = cam;
                    try {
                        final Surface surface = new Surface(st);
                        final CaptureRequest.Builder rb = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        rb.addTarget(surface);
                        cam.createCaptureSession(Collections.singletonList(surface),
                                new CameraCaptureSession.StateCallback() {
                                    @Override
                                    public void onConfigured(CameraCaptureSession s) {
                                        session = s;
                                        try {
                                            s.setRepeatingRequest(rb.build(), null, handler);
                                            setStatus("Camera2 ID " + id + " läuft · " + use);
                                        } catch (Throwable t) {
                                            setStatus("Vorschau-Fehler: " + t);
                                        }
                                    }

                                    @Override
                                    public void onConfigureFailed(CameraCaptureSession s) {
                                        setStatus("Session fehlgeschlagen (ID " + id + ")");
                                    }
                                }, handler);
                    } catch (Throwable t) {
                        setStatus("Fehler: " + t);
                    }
                }

                @Override
                public void onDisconnected(CameraDevice cam) {
                    setStatus("Getrennt (ID " + id + ") – evtl. von anderer App belegt");
                    cam.close();
                }

                @Override
                public void onError(CameraDevice cam, int error) {
                    setStatus("Kamera-Fehler " + error + " (ID " + id + ")");
                    cam.close();
                }
            }, handler);
        } catch (Throwable t) {
            setStatus("Öffnen fehlgeschlagen: " + t);
        }
    }

    private void openLegacy(final SurfaceTexture st) {
        handler.post(new Runnable() {
            @Override
            public void run() {
                try {
                    legacy = Camera.open(Integer.parseInt(id));
                    Camera.Parameters p = legacy.getParameters();
                    Camera.Size s = p.getPreviewSize();
                    legacy.setPreviewTexture(st);
                    legacy.startPreview();
                    setStatus("Alte API Index " + id + " läuft · " + s.width + "x" + s.height);
                } catch (Throwable t) {
                    setStatus("Alte API Index " + id + " fehlgeschlagen: " + t.getMessage());
                }
            }
        });
    }

    @Override
    protected void onPause() {
        super.onPause();
        closeAll();
        finish();
    }

    private void closeAll() {
        try { if (session != null) session.close(); } catch (Throwable ignored) { }
        try { if (device != null) device.close(); } catch (Throwable ignored) { }
        try {
            if (legacy != null) { legacy.stopPreview(); legacy.release(); }
        } catch (Throwable ignored) { }
        session = null; device = null; legacy = null;
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        closeAll();
        if (thread != null) thread.quitSafely();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) { }
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) { return true; }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) { }
}
