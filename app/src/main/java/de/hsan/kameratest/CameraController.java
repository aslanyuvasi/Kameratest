package de.hsan.kameratest;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CameraMetadata;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.util.Range;
import android.util.Size;
import android.view.Surface;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Öffnet die Rückfahrkamera.
 * "Automatisch": prüft jede Kamera, ob wirklich Bilder ankommen, und nimmt die erste, die funktioniert
 * (hinten zuerst). Wird die Kamera belegt (z. B. Rückwärtsgang), verbindet sie sich selbst neu.
 */
public class CameraController {

    public interface Listener {
        void onStatus(String text);
        void onCameraReady(String id, Size size);
    }

    public interface FrameSource { long frames(); }

    private final Context ctx;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler bg;

    private SurfaceTexture st;
    private Surface surface;
    private CameraDevice device;
    private CameraCaptureSession session;

    private FrameSource frames;
    private Listener listener;
    private String preferred;   // null = automatisch
    private String lastGood;
    private final List<String> candidates = new ArrayList<>();
    private int index;
    private boolean running;
    private int generation;
    private boolean verified;

    public CameraController(Context ctx) {
        this.ctx = ctx.getApplicationContext();
    }

    public void start(SurfaceTexture st, String preferredId, FrameSource fs, Listener l) {
        stop();
        this.st = st;
        this.preferred = preferredId;
        this.frames = fs;
        this.listener = l;
        this.surface = new Surface(st);
        thread = new HandlerThread("rueckcam");
        thread.start();
        bg = new Handler(thread.getLooper());
        running = true;
        buildCandidates();
        index = 0;
        tryCurrent();
    }

    public void stop() {
        running = false;
        generation++;
        main.removeCallbacksAndMessages(null);
        closeCamera();
        if (surface != null) { surface.release(); surface = null; }
        if (thread != null) { thread.quitSafely(); thread = null; }
    }

    private void buildCandidates() {
        candidates.clear();
        try {
            CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            String[] ids = cm.getCameraIdList();
            List<String> back = new ArrayList<>(), other = new ArrayList<>();
            for (String id : ids) {
                Integer f = cm.getCameraCharacteristics(id).get(CameraCharacteristics.LENS_FACING);
                if (f != null && f == CameraCharacteristics.LENS_FACING_BACK) back.add(id); else other.add(id);
            }
            if (preferred != null) {
                candidates.add(preferred);
            } else {
                if (lastGood != null) candidates.add(lastGood);
                for (String id : back) if (!candidates.contains(id)) candidates.add(id);
                for (String id : other) if (!candidates.contains(id)) candidates.add(id);
            }
        } catch (Throwable t) {
            status("Kameraliste nicht lesbar: " + t.getMessage());
        }
    }

    private void tryCurrent() {
        if (!running) return;
        if (candidates.isEmpty() || index >= candidates.size()) {
            status("Keine Kamera liefert ein Bild – neuer Versuch …");
            index = 0;
            buildCandidates();
            final int gen = generation;
            main.postDelayed(new Runnable() {
                @Override public void run() { if (gen == generation) tryCurrent(); }
            }, 3000);
            return;
        }
        open(candidates.get(index));
    }

    private void next() {
        closeCamera();
        index++;
        tryCurrent();
    }

    @SuppressLint("MissingPermission")
    private void open(final String id) {
        final int gen = generation;
        verified = false;
        try {
            final CameraManager cm = (CameraManager) ctx.getSystemService(Context.CAMERA_SERVICE);
            final CameraCharacteristics cc = cm.getCameraCharacteristics(id);
            final Size size = chooseSize(cc);
            st.setDefaultBufferSize(size.getWidth(), size.getHeight());
            status("Prüfe Kamera " + id + " …");

            cm.openCamera(id, new CameraDevice.StateCallback() {
                @Override
                public void onOpened(CameraDevice cam) {
                    if (gen != generation) { cam.close(); return; }
                    device = cam;
                    try {
                        final CaptureRequest.Builder rb = cam.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
                        rb.addTarget(surface);
                        tune(rb, cc);
                        cam.createCaptureSession(Collections.singletonList(surface),
                                new CameraCaptureSession.StateCallback() {
                                    @Override
                                    public void onConfigured(CameraCaptureSession s) {
                                        if (gen != generation) { s.close(); return; }
                                        session = s;
                                        try {
                                            s.setRepeatingRequest(rb.build(), null, bg);
                                        } catch (Throwable t) {
                                            failLater(gen);
                                            return;
                                        }
                                        verify(gen, id, size);
                                    }

                                    @Override
                                    public void onConfigureFailed(CameraCaptureSession s) { failLater(gen); }
                                }, bg);
                    } catch (Throwable t) {
                        failLater(gen);
                    }
                }

                @Override
                public void onDisconnected(CameraDevice cam) {
                    cam.close();
                    lostLater(gen);
                }

                @Override
                public void onError(CameraDevice cam, int error) {
                    cam.close();
                    lostLater(gen);
                }
            }, bg);
        } catch (Throwable t) {
            failLater(gen);
        }
    }

    /** Prüfung: kommen innerhalb von 2,5 s wirklich Bilder an? */
    private void verify(final int gen, final String id, final Size size) {
        final long start = frames.frames();
        main.postDelayed(new Runnable() {
            @Override public void run() {
                if (gen != generation || !running) return;
                if (frames.frames() > start + 3) {
                    lastGood = id;
                    verified = true;
                    if (listener != null) listener.onCameraReady(id, size);
                    status("Kamera " + id + " · " + size.getWidth() + "×" + size.getHeight());
                } else {
                    next();
                }
            }
        }, 2500);
    }

    private void failLater(final int gen) {
        main.post(new Runnable() {
            @Override public void run() { if (gen == generation && running) next(); }
        });
    }

    /** Kamera wurde weggenommen (z. B. Rückwärtsgang) – nach 2 s neu verbinden. */
    private void lostLater(final int gen) {
        main.post(new Runnable() {
            @Override public void run() {
                if (gen != generation || !running) return;
                if (!verified) { next(); return; }
                closeCamera();
                status("Kamera belegt – verbinde neu …");
                final int g2 = ++generation;
                main.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (g2 != generation || !running) return;
                        buildCandidates();
                        index = 0;
                        tryCurrent();
                    }
                }, 2000);
            }
        });
    }

    private void closeCamera() {
        try { if (session != null) session.close(); } catch (Throwable ignored) { }
        try { if (device != null) device.close(); } catch (Throwable ignored) { }
        session = null;
        device = null;
    }

    /** Beste Bildqualität einstellen, soweit die Kamera es kann. */
    private static void tune(CaptureRequest.Builder rb, CameraCharacteristics cc) {
        try { rb.set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO); } catch (Throwable ignored) { }
        try { rb.set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_ON); } catch (Throwable ignored) { }
        try { rb.set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO); } catch (Throwable ignored) { }
        try {
            int[] nr = cc.get(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES);
            if (contains(nr, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY))
                rb.set(CaptureRequest.NOISE_REDUCTION_MODE, CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY);
        } catch (Throwable ignored) { }
        try {
            int[] em = cc.get(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES);
            if (contains(em, CameraMetadata.EDGE_MODE_HIGH_QUALITY))
                rb.set(CaptureRequest.EDGE_MODE, CameraMetadata.EDGE_MODE_HIGH_QUALITY);
        } catch (Throwable ignored) { }
        try {
            Range<Integer>[] ranges = cc.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES);
            if (ranges != null && ranges.length > 0) {
                Range<Integer> best = ranges[0];
                for (Range<Integer> r : ranges) {
                    if (r.getUpper() > best.getUpper()
                            || (r.getUpper().equals(best.getUpper()) && r.getLower() > best.getLower())) best = r;
                }
                rb.set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, best);
            }
        } catch (Throwable ignored) { }
    }

    private static boolean contains(int[] a, int v) {
        if (a == null) return false;
        for (int x : a) if (x == v) return true;
        return false;
    }

    /** Größte 16:9-Auflösung bis Full HD, sonst größte bis Full HD. */
    static Size chooseSize(CameraCharacteristics cc) {
        StreamConfigurationMap map = cc.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
        Size[] sizes = map == null ? null : map.getOutputSizes(SurfaceTexture.class);
        if (sizes == null || sizes.length == 0) return new Size(1280, 720);
        Size best169 = null, best = null;
        for (Size s : sizes) {
            if (s.getWidth() > 1920 || s.getHeight() > 1080) continue;
            long a = (long) s.getWidth() * s.getHeight();
            if (best == null || a > (long) best.getWidth() * best.getHeight()) best = s;
            if (s.getWidth() * 9 == s.getHeight() * 16
                    && (best169 == null || a > (long) best169.getWidth() * best169.getHeight())) best169 = s;
        }
        if (best169 != null) return best169;
        if (best != null) return best;
        return sizes[0];
    }

    private void status(final String s) {
        main.post(new Runnable() {
            @Override public void run() { if (listener != null) listener.onStatus(s); }
        });
    }
}
