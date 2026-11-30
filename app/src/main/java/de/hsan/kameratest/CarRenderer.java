package de.hsan.kameratest;

import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.opengl.Matrix;

import java.nio.FloatBuffer;
import java.util.ArrayList;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

/**
 * Eigenes, selbst modelliertes 3D-Auto im Stil eines Suzuki Swift (Kompakt-Schrägheck, 5-Türer).
 * Maße in Metern: ca. 3,85 m lang, 1,72 m breit, 1,51 m hoch. Wischen = drehen.
 */
public class CarRenderer implements GLSurfaceView.Renderer {

    private static final String VS =
            "uniform mat4 uMVP; attribute vec3 aPos; attribute vec3 aNor; attribute vec3 aCol;\n" +
            "varying vec3 vNor; varying vec3 vCol; varying vec3 vPos;\n" +
            "void main(){ vNor=aNor; vCol=aCol; vPos=aPos; gl_Position=uMVP*vec4(aPos,1.0); }";

    private static final String FS =
            "precision mediump float;\n" +
            "uniform vec3 uBody; uniform vec3 uEye;\n" +
            "varying vec3 vNor; varying vec3 vCol; varying vec3 vPos;\n" +
            "void main(){\n" +
            " bool body = vCol.r < -0.5; bool glass = vCol.r < -1.5;\n" +
            " vec3 col = glass ? vec3(0.07,0.09,0.12) : (body ? uBody : vCol);\n" +
            " vec3 N = normalize(vNor); vec3 V = normalize(uEye - vPos);\n" +
            " if (dot(N,V) < 0.0) N = -N;\n" +
            " vec3 L = normalize(vec3(-0.45,0.85,0.35)); vec3 L2 = normalize(vec3(0.6,0.4,-0.7));\n" +
            " float d = max(dot(N,L),0.0) + 0.35*max(dot(N,L2),0.0);\n" +
            " float spec = 0.0;\n" +
            " if (body || glass) { vec3 H = normalize(L+V); spec = pow(max(dot(N,H),0.0), glass ? 60.0 : 28.0) * (glass ? 0.9 : 0.55);\n" +
            "   float fres = pow(1.0 - max(dot(N,V),0.0), 3.0); spec += fres * 0.25; }\n" +
            " vec3 c = col * (0.32 + 0.8*d) + vec3(spec);\n" +
            " gl_FragColor = vec4(c, 1.0); }";

    // Marker-Farben: Karosseriefarbe und Glas werden im Shader gesetzt.
    private static final float[] BODY = {-1f, 0f, 0f};
    private static final float[] GLASS = {-2f, 0f, 0f};
    private static final float[] BLACK = {0.03f, 0.03f, 0.035f};
    private static final float[] TIRE = {0.05f, 0.05f, 0.055f};
    private static final float[] RIM = {0.62f, 0.64f, 0.68f};
    private static final float[] LIGHT = {0.85f, 0.87f, 0.9f};
    private static final float[] RED = {0.7f, 0.04f, 0.05f};
    private static final float[] AMBER = {0.9f, 0.5f, 0.05f};
    private static final float[] PLATE = {0.92f, 0.92f, 0.92f};
    private static final float[] FLOOR = {0.13f, 0.13f, 0.16f};
    private static final float[] SHADOW = {0.02f, 0.02f, 0.025f};

    private final ArrayList<Float> data = new ArrayList<>();
    private FloatBuffer vbuf;
    private int vcount;
    private int prog;

    private final float[] proj = new float[16], view = new float[16], mvp = new float[16];
    private float aspect = 1f;

    public volatile float yaw = 35f;     // 0 = von hinten
    public volatile float pitch = 24f;
    public volatile float[] bodyColor = {0.29f, 0.10f, 0.13f};

    public CarRenderer() {
        buildCar();
    }

    // ---------------- Modell ----------------

    private void buildCar() {
        // Unterbau: {z, yUnten, yOben(Gürtellinie), halbeBreiteUnten, halbeBreiteOben}; vorne = -z
        float[][] lower = {
                {-1.93f, 0.30f, 0.60f, 0.66f, 0.56f},
                {-1.84f, 0.24f, 0.74f, 0.80f, 0.70f},
                {-1.55f, 0.42f, 0.84f, 0.86f, 0.78f},
                {-1.00f, 0.42f, 0.92f, 0.86f, 0.80f},
                {-0.62f, 0.42f, 0.96f, 0.86f, 0.80f},
                { 1.45f, 0.42f, 1.00f, 0.86f, 0.80f},
                { 1.80f, 0.26f, 1.00f, 0.83f, 0.77f},
                { 1.92f, 0.34f, 0.96f, 0.76f, 0.70f},
        };
        float[][] lowerTop = new float[lower.length - 1][];
        for (int i = 0; i < lowerTop.length; i++) lowerTop[i] = BODY;
        loft(lower, BODY, lowerTop, BODY, BODY, BLACK);

        // Kabine: Frontscheibe, Dach, Heckscheibe
        float[][] cabin = {
                {-0.62f, 0.96f, 0.99f, 0.79f, 0.77f},
                { 0.08f, 0.98f, 1.47f, 0.79f, 0.62f},
                { 1.30f, 1.00f, 1.51f, 0.79f, 0.63f},
                { 1.72f, 1.00f, 1.34f, 0.78f, 0.62f},
                { 1.80f, 1.00f, 1.02f, 0.77f, 0.74f},
        };
        float[][] cabinTop = {GLASS, BODY, GLASS, BODY};
        loft(cabin, GLASS, cabinTop, GLASS, BODY, BLACK);

        // Räder
        float[] axles = {-1.20f, 1.23f};
        for (float z : axles) {
            wheel(-0.78f, z);
            wheel(0.78f, z);
        }
        // Schweller zwischen den Rädern
        box(0f, 0.33f, 0.02f, 0.84f, 0.10f, 0.88f, BLACK);

        // Front: große Scheinwerfer, Grill, Nebelscheinwerfer, Kennzeichen
        box(-0.52f, 0.70f, -1.86f, 0.24f, 0.10f, 0.08f, LIGHT);
        box(0.52f, 0.70f, -1.86f, 0.24f, 0.10f, 0.08f, LIGHT);
        box(0f, 0.55f, -1.92f, 0.36f, 0.09f, 0.03f, BLACK);
        box(0f, 0.32f, -1.90f, 0.50f, 0.06f, 0.03f, BLACK);
        box(-0.58f, 0.36f, -1.86f, 0.10f, 0.05f, 0.02f, LIGHT);
        box(0.58f, 0.36f, -1.86f, 0.10f, 0.05f, 0.02f, LIGHT);
        box(0f, 0.43f, -1.94f, 0.25f, 0.055f, 0.01f, PLATE);

        // Heck: senkrechte Rückleuchten, Kennzeichen, Stoßfänger, Dachspoiler
        box(-0.68f, 0.84f, 1.88f, 0.09f, 0.17f, 0.05f, RED);
        box(0.68f, 0.84f, 1.88f, 0.09f, 0.17f, 0.05f, RED);
        box(-0.68f, 0.70f, 1.89f, 0.08f, 0.03f, 0.05f, AMBER);
        box(0.68f, 0.70f, 1.89f, 0.08f, 0.03f, 0.05f, AMBER);
        box(0f, 0.62f, 1.935f, 0.25f, 0.055f, 0.01f, PLATE);
        box(0f, 0.30f, 1.90f, 0.72f, 0.06f, 0.04f, BLACK);
        box(0f, 1.49f, 1.66f, 0.60f, 0.025f, 0.10f, BODY);

        // Außenspiegel (Karosseriefarbe)
        box(-0.93f, 1.06f, -0.45f, 0.08f, 0.06f, 0.10f, BODY);
        box(0.93f, 1.06f, -0.45f, 0.08f, 0.06f, 0.10f, BODY);

        // Boden und Schatten
        disk(0f, 0.002f, 0f, 2.1f, 3.0f, FLOOR);
        disk(0f, 0.006f, 0f, 1.05f, 2.05f, SHADOW);

        float[] arr = new float[data.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = data.get(i);
        vcount = arr.length / 9;
        vbuf = GlUtil.floats(arr);
    }

    private void loft(float[][] s, float[] side, float[][] top, float[] frontCap, float[] rearCap, float[] bottom) {
        for (int i = 0; i < s.length - 1; i++) {
            float[][] a = pts(s[i]), b = pts(s[i + 1]);
            // a/b: 0=LU, 1=LO, 2=RO, 3=RU
            quad(a[0], b[0], b[1], a[1], side);
            quad(a[3], b[3], b[2], a[2], side);
            quad(a[1], b[1], b[2], a[2], top[i]);
            quad(a[0], b[0], b[3], a[3], bottom);
        }
        float[][] f = pts(s[0]), r = pts(s[s.length - 1]);
        quad(f[0], f[1], f[2], f[3], frontCap);
        quad(r[0], r[1], r[2], r[3], rearCap);
    }

    private static float[][] pts(float[] s) {
        return new float[][]{
                {-s[3], s[1], s[0]}, {-s[4], s[2], s[0]}, {s[4], s[2], s[0]}, {s[3], s[1], s[0]}};
    }

    private void wheel(float x, float z) {
        int n = 24;
        float r = 0.30f, rim = 0.19f, w = 0.10f, y = 0.30f;
        float out = x < 0 ? -1 : 1;
        float xo = x + out * w, xi = x - out * w;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            float y0 = y + (float) Math.sin(a0) * r, z0 = z + (float) Math.cos(a0) * r;
            float y1 = y + (float) Math.sin(a1) * r, z1 = z + (float) Math.cos(a1) * r;
            float ry0 = y + (float) Math.sin(a0) * rim, rz0 = z + (float) Math.cos(a0) * rim;
            float ry1 = y + (float) Math.sin(a1) * rim, rz1 = z + (float) Math.cos(a1) * rim;
            quad(new float[]{xo, y0, z0}, new float[]{xo, y1, z1}, new float[]{xi, y1, z1}, new float[]{xi, y0, z0}, TIRE);
            quad(new float[]{xo, y0, z0}, new float[]{xo, y1, z1}, new float[]{xo, ry1, rz1}, new float[]{xo, ry0, rz0}, TIRE);
            float[] spokeCol = (i % 4 == 0) ? BLACK : RIM;
            tri(new float[]{xo + out * 0.005f, y, z}, new float[]{xo + out * 0.005f, ry0, rz0}, new float[]{xo + out * 0.005f, ry1, rz1}, spokeCol);
            tri(new float[]{xi, y, z}, new float[]{xi, y0, z0}, new float[]{xi, y1, z1}, TIRE);
        }
    }

    private void box(float cx, float cy, float cz, float hx, float hy, float hz, float[] c) {
        float[][] p = new float[8][];
        for (int i = 0; i < 8; i++) {
            p[i] = new float[]{cx + ((i & 1) == 0 ? -hx : hx), cy + ((i & 2) == 0 ? -hy : hy), cz + ((i & 4) == 0 ? -hz : hz)};
        }
        quad(p[0], p[1], p[3], p[2], c);
        quad(p[4], p[5], p[7], p[6], c);
        quad(p[0], p[1], p[5], p[4], c);
        quad(p[2], p[3], p[7], p[6], c);
        quad(p[0], p[2], p[6], p[4], c);
        quad(p[1], p[3], p[7], p[5], c);
    }

    private void disk(float cx, float y, float cz, float rx, float rz, float[] c) {
        int n = 40;
        for (int i = 0; i < n; i++) {
            double a0 = Math.PI * 2 * i / n, a1 = Math.PI * 2 * (i + 1) / n;
            tri(new float[]{cx, y, cz},
                    new float[]{cx + (float) Math.cos(a0) * rx, y, cz + (float) Math.sin(a0) * rz},
                    new float[]{cx + (float) Math.cos(a1) * rx, y, cz + (float) Math.sin(a1) * rz}, c);
        }
    }

    private void quad(float[] a, float[] b, float[] c, float[] d, float[] col) {
        tri(a, b, c, col);
        tri(a, c, d, col);
    }

    private void tri(float[] a, float[] b, float[] c, float[] col) {
        float ux = b[0] - a[0], uy = b[1] - a[1], uz = b[2] - a[2];
        float vx = c[0] - a[0], vy = c[1] - a[1], vz = c[2] - a[2];
        float nx = uy * vz - uz * vy, ny = uz * vx - ux * vz, nz = ux * vy - uy * vx;
        float len = (float) Math.sqrt(nx * nx + ny * ny + nz * nz);
        if (len < 1e-7f) return;
        nx /= len; ny /= len; nz /= len;
        for (float[] p : new float[][]{a, b, c}) {
            data.add(p[0]); data.add(p[1]); data.add(p[2]);
            data.add(nx); data.add(ny); data.add(nz);
            data.add(col[0]); data.add(col[1]); data.add(col[2]);
        }
    }

    // ---------------- Zeichnen ----------------

    @Override
    public void onSurfaceCreated(GL10 gl, EGLConfig config) {
        prog = GlUtil.program(VS, FS);
        GLES20.glEnable(GLES20.GL_DEPTH_TEST);
        GLES20.glDisable(GLES20.GL_CULL_FACE);
    }

    @Override
    public void onSurfaceChanged(GL10 gl, int width, int height) {
        GLES20.glViewport(0, 0, width, height);
        aspect = (float) width / Math.max(1, height);
        Matrix.perspectiveM(proj, 0, 32f, aspect, 0.5f, 60f);
    }

    @Override
    public void onDrawFrame(GL10 gl) {
        GLES20.glClearColor(0.07f, 0.07f, 0.09f, 1f);
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT | GLES20.GL_DEPTH_BUFFER_BIT);

        float dist = aspect < 1f ? 7.6f / Math.max(0.45f, aspect) * 0.62f + 2.2f : 8.2f;
        double y = Math.toRadians(yaw), p = Math.toRadians(pitch);
        float ex = (float) (dist * Math.cos(p) * Math.sin(y));
        float ey = (float) (dist * Math.sin(p)) + 0.6f;
        float ez = (float) (dist * Math.cos(p) * Math.cos(y));
        Matrix.setLookAtM(view, 0, ex, ey, ez, 0f, 0.65f, 0f, 0f, 1f, 0f);
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0);

        GLES20.glUseProgram(prog);
        int aPos = GLES20.glGetAttribLocation(prog, "aPos");
        int aNor = GLES20.glGetAttribLocation(prog, "aNor");
        int aCol = GLES20.glGetAttribLocation(prog, "aCol");
        vbuf.position(0);
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 36, vbuf);
        GLES20.glEnableVertexAttribArray(aPos);
        vbuf.position(3);
        GLES20.glVertexAttribPointer(aNor, 3, GLES20.GL_FLOAT, false, 36, vbuf);
        GLES20.glEnableVertexAttribArray(aNor);
        vbuf.position(6);
        GLES20.glVertexAttribPointer(aCol, 3, GLES20.GL_FLOAT, false, 36, vbuf);
        GLES20.glEnableVertexAttribArray(aCol);

        float[] bc = bodyColor;
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(prog, "uMVP"), 1, false, mvp, 0);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(prog, "uBody"), bc[0], bc[1], bc[2]);
        GLES20.glUniform3f(GLES20.glGetUniformLocation(prog, "uEye"), ex, ey, ez);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, vcount);
    }
}
