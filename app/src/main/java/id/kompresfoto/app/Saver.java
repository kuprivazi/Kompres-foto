package id.kompresfoto.app;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.provider.MediaStore;

import java.io.IOException;
import java.io.OutputStream;

/** Menyimpan JPG langsung ke galeri (MediaStore), di memori internal atau kartu memori. */
final class Saver {

    static final String FOLDER = "Pictures/KompresFoto";

    private Saver() {
    }

    /** [0] = memori internal, [1] = nama volume kartu memori (null bila tidak ada). */
    static String[] volumes(Context ctx) {
        String sd = null;
        try {
            for (String v : MediaStore.getExternalVolumeNames(ctx)) {
                if (!MediaStore.VOLUME_EXTERNAL_PRIMARY.equals(v)) {
                    sd = v;
                    break;
                }
            }
        } catch (Throwable ignored) {
        }
        return new String[]{MediaStore.VOLUME_EXTERNAL_PRIMARY, sd};
    }

    static void save(Context ctx, byte[] data, String displayName, String volume) throws IOException {
        ContentResolver cr = ctx.getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.Images.Media.DISPLAY_NAME, displayName);
        v.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
        v.put(MediaStore.Images.Media.RELATIVE_PATH, FOLDER);
        v.put(MediaStore.Images.Media.DATE_TAKEN, System.currentTimeMillis());
        v.put(MediaStore.Images.Media.IS_PENDING, 1);

        Uri uri = cr.insert(MediaStore.Images.Media.getContentUri(volume), v);
        if (uri == null) throw new IOException("Gagal membuat berkas di galeri");
        try {
            try (OutputStream os = cr.openOutputStream(uri)) {
                if (os == null) throw new IOException("Gagal membuka berkas tujuan");
                os.write(data);
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Images.Media.IS_PENDING, 0);
            cr.update(uri, done, null, null);
        } catch (IOException | RuntimeException e) {
            try {
                cr.delete(uri, null, null);
            } catch (Exception ignored) {
            }
            throw e;
        }
    }
}
