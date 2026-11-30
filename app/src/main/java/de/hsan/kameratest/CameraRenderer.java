package de.hsan.kameratest;

import android.graphics.SurfaceTexture;
import android.opengl.GLES11Ext;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Handler;
import android.os.Looper;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Zeichnet das Kamerabild per OpenGL und verbessert es dabei:
 * automatische Helligkeit, Kontrast, Farbe und Schärfe (nachts weniger Schärfe, damit kein Rauschen).
 */
public class CameraRenderer implements GLSurfaceView.Renderer, SurfaceTexture.OnFrameAvailableListener {

    public interface Callback { void onSurfaceTextureReady(SurfaceTexture st); }

    private static final String VS =
            "attribute vec4 aPos; attribute vec2 aTex;\n" +
            "uniform mat4 uSt; uniform vec2 uScale; uniform vec2 uPosScale; uniform float uMirror;\n" +
            "varying vec2 vTex;\n" +
            "void main(){ vec2 t=aTex; if(uMirror>0.5) t.x=1.0-t.x; t=(t-0.5)*uScale+0.5;\n" +
            " vTex=(uSt*vec4(t,0.0,1.0)).xy; gl_Position=vec4(aPos.xy*uPosScale,0.0,1.0); }";

    private static final String FS =
            "#extension GL_OES_EGL_image_external : require\n" +
            "precision mediump float;\n" +
            "uniform samplerExternalOES sTex; varying vec2 vTex;\n" +
            "uniform float uGain; uniform float uContrast; uniform float uSat; uniform float uSharp; uniform vec2 uTexel;\n" +
            "void main(){ vec3 c=texture2D(sTex,vTex).rgb;\n" +
            " if(uSharp>0.01){ vec3 n=texture2D(sTex,vTex+vec2(uTexel.x,0.0)).rgb+texture2D(sTex,vTex-vec2(uTexel.x,0.0)).rgb\n" +
            "   +texture2D(sTex,vTex+vec2(0.0,uTexel.y)).rgb+texture2D(sTex,vTex-vec2(0.0,uTexel.y)).rgb;\n" +
            "   c=c+uSharp*(c-n*0.25); }\n" +
            " c=c*uGain; c=(c-0.5)*uContrast+0.5;\n" +
            " float l=dot(c,vec3(0.299,0.587,0.114)); c=mix(vec3(l),c,uSat);\n" +
            " gl_FragColor=vec4(clamp(c,0.0,1.0),1.0); }";

    private final GLSurfaceView view;
    private final Callback callback;
    private final Handler main = new Handler(Looper.getMainLooper());

    private SurfaceTexture st;
    private int tex, prog;
    private final float[] stMatrix = new float[16];
    private FloatBuffer quad;
    private volatile boolean frameAvailable;
    private volatile long frames;
    private int viewW = 1, viewH = 1;
    private long drawCount;
    private final ByteBuffer probe = ByteBuffer.allocateDirect(64 * 64 * 4).order(ByteOrder.nativeOrder());

    // Einstellungen (vom UI-Thread gesetzt)
    public volatile boolean mirror;
    public volatile boolean fill = true;
    public volatile float zoom = 1f;       // 1..2
    public volatile float enhance = 0.6f;  // 0..1
    public volatile int camW = 1920, camH = 1080;

    // Automatik-Zustand
    private float gain = 1f;
    private float lum = 0.4f;

    public CameraRenderer(GLSurfaceView view, Callback callback) {
        this.view = view;
        this.callback = callback;
    }

    public long frames() { return frames; }

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        int[] t = new int[1];
        GLES20.glGenTextures(1, t, 0);
        tex = t[0];
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE);

        st = new SurfaceTexture(tex);
        st.setOnFrameAvailableListener(this);

        prog = GlUtil.program(VS, FS);
        float[] q = {
                -1, -1, 0, 0,
                 1, -1, 1, 0,
                -1,  1, 0, 1,
                 1,  1, 1, 1 };
        quad = GlUtil.floats(q);
        gain = 1f;

        final SurfaceTexture s = st;
        main.post(new Runnable() {
            @Override public void run() { callback.onSurfaceTextureReady(s); }
        });
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        viewW = Math.max(1, width);
        viewH = Math.max(1, height);
        GLES20.glViewport(0, 0, viewW, viewH);
    }

    @Override
    public void onFrameAvailable(SurfaceTexture surfaceTexture) {
        frameAvailable = true;
        frames++;
        view.requestRender();
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        GLES20.glClearColor(0f, 0f, 0f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
        if (st == null) return;
        if (frameAvailable) {
            frameAvailable = false;
            try {
                st.updateTexImage();
                st.getTransformMatrix(stMatrix);
            } catch (Throwable ignored) {
                return;
            }
        }
        if (frames == 0) return;

        float viewAspect = (float) viewW / viewH;
        float camAspect = (float) camW / camH;
        float sx = 1f, sy = 1f, px = 1f, py = 1f;
        if (fill) {
            if (viewAspect < camAspect) sx = viewAspect / camAspect; else sy = camAspect / viewAspect;
        } else {
            if (camAspect > viewAspect) py = viewAspect / camAspect; else px = camAspect / viewAspect;
        }
        float z = Math.max(1f, zoom);
        sx /= z;
        sy /= z;

        float e = enhance;
        float sharp = e * 0.9f * Math.min(1f, Math.max(0f, (lum - 0.08f) * 4f));

        GLES20.glUseProgram(prog);
        int aPos = GLES20.glGetAttribLocation(prog, "aPos");
        int aTex = GLES20.glGetAttribLocation(prog, "aTex");
        quad.position(0);
        GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aPos);
        quad.position(2);
        GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 16, quad);
        GLES20.glEnableVertexAttribArray(aTex);

        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "uSt"), 1, false, stMatrix, 0);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uScale"), sx, sy);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uPosScale"), px, py);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uMirror"), mirror ? 1f : 0f);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uGain"), e > 0.01f ? gain : 1f);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uContrast"), 1f + 0.25f * e);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uSat"), 1f + 0.2f * e);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(prog, "uSharp"), sharp);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(prog, "uTexel"), 1f / camW, 1f / camH);

        GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, tex);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(prog, "sTex"), 0);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4);

        // Automatische Helligkeit: alle 8 Bilder die Bildmitte messen und nachregeln.
        if (++drawCount % 8 == 0) measure(e);
    }

    private void measure(float e) {
        int w = Math.min(64, viewW), h = Math.min(64, viewH);
        probe.position(0);
        GLES20.glReadPixels((viewW - w) / 2, (viewH - h) / 3, w, h,
                GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, probe);
        long sum = 0;
        int n = w * h;
        for (int i = 0; i < n; i++) {
            int r = probe.get(i * 4) & 0xff, g = probe.get(i * 4 + 1) & 0xff, b = probe.get(i * 4 + 2) & 0xff;
            sum += (r * 299 + g * 587 + b * 114) / 1000;
        }
        float shown = sum / (float) n / 255f;
        float raw = shown / Math.max(0.2f, gain);
        lum = lum * 0.7f + raw * 0.3f;
        if (e <= 0.01f) { gain = 1f; return; }
        float target = 0.42f;
        float desired = target / Math.max(0.03f, lum);
        float maxGain = 1f + 2f * e;
        desired = Math.max(0.85f, Math.min(maxGain, desired));
        gain = gain * 0.85f + desired * 0.15f;
    }
}
