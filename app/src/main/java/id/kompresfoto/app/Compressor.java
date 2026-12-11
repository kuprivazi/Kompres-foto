package id.kompresfoto.app;

import android.content.ContentResolver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.OpenableColumns;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;

/**
 * Mesin kompres. Strateginya: jaga kualitas JPG tetap tinggi, dan kalau belum muat
 * di target, kecilkan resolusi secukupnya (bukan menurunkan kualitas terus-menerus).
 */
final class Compressor {

    static final int LOW = 0;
    static final int MEDIUM = 1;
    static final int GOOD = 2;

    /** Batas ukuran (byte). Sengaja sedikit di bawah 100/300 KB dan 1 MB agar aman di hitungan 1000 maupun 1024. */
    static final long[] TARGET = {99_000L, 299_000L, 999_000L};
    /** Kualitas JPG minimum yang dipertahankan sebelum resolusi diturunkan. */
    static final int[] FLOOR_Q = {70, 78, 85};
    /** Sisi terpanjang maksimum untuk titik awal tiap preset. */
    static final int[] START_SIDE = {1600, 2400, 4096};

    private static final int MAX_Q = 95;
    private static final int MIN_SIDE = 480;

    static final class Info {
        String name;
        long size;
        String mime;
    }

    static final class Result {
        byte[] data;
        boolean copiedAsIs;
        boolean fits;
    }

    private Compressor() {
    }

    static Info query(ContentResolver cr, Uri uri) {
        Info info = new Info();
        try {
            info.mime = cr.getType(uri);
        } catch (Exception ignored) {
        }
        try (Cursor c = cr.query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int ni = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                int si = c.getColumnIndex(OpenableColumns.SIZE);
                if (ni >= 0 && !c.isNull(ni)) info.name = c.getString(ni);
                if (si >= 0 && !c.isNull(si)) info.size = c.getLong(si);
            }
        } catch (Exception ignored) {
        }
        return info;
    }

    static Result compress(ContentResolver cr, Uri uri, int preset, long originalSize, String mime)
            throws IOException {
        final long target = TARGET[preset];

        // Sudah kecil dan sudah JPG: salin apa adanya, tidak diapa-apakan (tanpa penurunan kualitas).
        if (originalSize > 0 && originalSize <= target && "image/jpeg".equals(mime)) {
            byte[] raw = readAll(cr, uri);
            if (raw.length <= target) {
                Result r = new Result();
                r.data = raw;
                r.copiedAsIs = true;
                r.fits = true;
                return r;
            }
        }

        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream in = cr.openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException("Bukan file gambar yang bisa dibaca");
        }
        int orientation = readOrientation(cr, uri);

        // Decode hemat memori: langsung diperkecil (pangkat 2) bila jauh lebih besar dari kebutuhan.
        int cap = START_SIDE[preset];
        int longSide = Math.max(bounds.outWidth, bounds.outHeight);
        int sample = 1;
        while (longSide / (sample * 2) >= cap) sample *= 2;

        Bitmap src;
        try {
            src = decode(cr, uri, sample);
        } catch (OutOfMemoryError e) {
            src = decode(cr, uri, sample * 2);
        }
        src = applyOrientation(src, orientation);
        src = flattenAlpha(src);

        try {
            return fit(src, target, FLOOR_Q[preset], cap);
        } finally {
            src.recycle();
        }
    }

    private static Result fit(Bitmap src, long target, int floorQ, int cap) throws IOException {
        final int w = src.getWidth();
        final int h = src.getHeight();
        final int longSide = Math.max(w, h);
        final double minScale = Math.min(1.0, (double) MIN_SIDE / longSide);
        double scale = Math.min(1.0, (double) cap / longSide);

        byte[] best = null;
        boolean fits = false;

        for (int i = 0; i < 12 && best == null; i++) {
            if (i == 11) scale = minScale; // pengaman: pasti berhenti
            scale = Math.max(scale, minScale);
            int tw = Math.max(1, (int) Math.round(w * scale));
            int th = Math.max(1, (int) Math.round(h * scale));
            Bitmap cur = scaleTo(src, tw, th);
            try {
                byte[] first = encode(cur, floorQ);
                boolean atMin = scale <= minScale + 1e-9;
                if (first.length <= target) {
                    // Muat dengan kualitas dasar: cari kualitas tertinggi yang masih muat.
                    best = first;
                    fits = true;
                    int lo = floorQ;
                    int hi = MAX_Q;
                    while (lo < hi) {
                        int mid = (lo + hi + 1) / 2;
                        byte[] t = encode(cur, mid);
                        if (t.length <= target) {
                            best = t;
                            lo = mid;
                        } else {
                            hi = mid - 1;
                        }
                    }
                } else if (atMin) {
                    // Pilihan terakhir untuk gambar yang sangat "berisik": turunkan kualitas.
                    byte[] last = first;
                    int q = floorQ;
                    while (q > 35) {
                        q -= 5;
                        last = encode(cur, q);
                        if (last.length <= target) break;
                    }
                    best = last;
                    fits = last.length <= target;
                } else {
                    // Terlalu besar: perkirakan skala yang pas (ukuran berkisar dengan jumlah piksel).
                    double ratio = Math.sqrt((double) target / first.length) * 0.97;
                    scale *= Math.min(0.93, ratio);
                }
            } finally {
                if (cur != src) cur.recycle();
            }
        }

        Result r = new Result();
        r.data = best;
        r.fits = fits;
        return r;
    }

    // ---------- Gambar ----------

    private static Bitmap decode(ContentResolver cr, Uri uri, int sample) throws IOException {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inSampleSize = sample;
        o.inPreferredConfig = Bitmap.Config.ARGB_8888;
        try (InputStream in = cr.openInputStream(uri)) {
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            if (b == null) throw new IOException("Gagal membaca gambar");
            return b;
        }
    }

    /** Memperkecil bertahap (dibagi dua) agar hasil tetap tajam dan tidak bergerigi. */
    private static Bitmap scaleTo(Bitmap src, int w, int h) {
        if (w >= src.getWidth() && h >= src.getHeight()) return src;
        Bitmap b = src;
        while (b.getWidth() / 2 >= w && b.getHeight() / 2 >= h) {
            Bitmap n = Bitmap.createScaledBitmap(b, b.getWidth() / 2, b.getHeight() / 2, true);
            if (n != b && b != src) b.recycle();
            b = n;
        }
        if (b.getWidth() != w || b.getHeight() != h) {
            Bitmap n = Bitmap.createScaledBitmap(b, w, h, true);
            if (n != b && b != src) b.recycle();
            b = n;
        }
        return b;
    }

    private static byte[] encode(Bitmap b, int quality) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(
                Math.max(64 * 1024, b.getWidth() * b.getHeight() / 10));
        if (!b.compress(Bitmap.CompressFormat.JPEG, quality, out)) {
            throw new IOException("Gagal membuat JPG");
        }
        return out.toByteArray();
    }

    private static Bitmap flattenAlpha(Bitmap b) {
        if (!b.hasAlpha()) return b;
        Bitmap r = Bitmap.createBitmap(b.getWidth(), b.getHeight(), Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(r);
        c.drawColor(Color.WHITE);
        c.drawBitmap(b, 0, 0, null);
        b.recycle();
        return r;
    }

    private static int readOrientation(ContentResolver cr, Uri uri) {
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) return 1;
            return new ExifInterface(in).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        } catch (Exception e) {
            return 1;
        }
    }

    private static Bitmap applyOrientation(Bitmap b, int orientation) {
        Matrix m = new Matrix();
        switch (orientation) {
            case 2: m.postScale(-1f, 1f); break;
            case 3: m.postRotate(180f); break;
            case 4: m.postScale(1f, -1f); break;
            case 5: m.postRotate(90f); m.postScale(-1f, 1f); break;
            case 6: m.postRotate(90f); break;
            case 7: m.postRotate(-90f); m.postScale(-1f, 1f); break;
            case 8: m.postRotate(-90f); break;
            default: return b;
        }
        Bitmap r = Bitmap.createBitmap(b, 0, 0, b.getWidth(), b.getHeight(), m, true);
        if (r != b) b.recycle();
        return r;
    }

    /** Thumbnail kecil untuk daftar. Mengembalikan null bila gagal. */
    static Bitmap thumbnail(ContentResolver cr, Uri uri, int px) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            try (InputStream in = cr.openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, o);
            }
            int ls = Math.max(o.outWidth, o.outHeight);
            int s = 1;
            while (ls / (s * 2) >= px) s *= 2;
            BitmapFactory.Options d = new BitmapFactory.Options();
            d.inSampleSize = s;
            Bitmap b;
            try (InputStream in = cr.openInputStream(uri)) {
                b = BitmapFactory.decodeStream(in, null, d);
            }
            if (b == null) return null;
            return applyOrientation(b, readOrientation(cr, uri));
        } catch (Throwable t) {
            return null;
        }
    }

    private static byte[] readAll(ContentResolver cr, Uri uri) throws IOException {
        try (InputStream in = cr.openInputStream(uri)) {
            if (in == null) throw new IOException("Tidak bisa membuka file");
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[32 * 1024];
            int n;
            while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
            return out.toByteArray();
        }
    }
}
