package id.kompresfoto.app;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.text.format.Formatter;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.Window;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int MAX_PHOTOS = 20;
    private static final int REQ_PICK = 1;

    private static final int TEAL = 0xFF0FB5A6;
    private static final int GREEN = 0xFF63D471;
    private static final int INK = 0xFF16302B;
    private static final int MUTED = 0xFF6B8580;
    private static final int CARD = 0xFFFFFFFF;
    private static final int LINE = 0xFFDDEDE8;
    private static final int OK = 0xFF1E9E55;
    private static final int WARN = 0xFFC77700;
    private static final int ERR = 0xFFD9534F;

    private static final int WAITING = 0;
    private static final int WORKING = 1;
    private static final int DONE = 2;
    private static final int FAILED = 3;

    private static final String[] PRESET_NAME = {"Low", "Medium", "Bagus"};
    private static final String[] PRESET_SUB = {"< 100 KB", "< 300 KB", "< 1 MB"};
    private static final String[] PRESET_HINT = {
            "Paling ringan, cocok untuk dikirim lewat chat.",
            "Seimbang: tetap tajam di layar HP, ukuran kecil.",
            "Paling tajam: detail terjaga, tetap di bawah 1 MB."
    };

    private static final class Item {
        Uri uri;
        String name;
        long size;
        String mime;
        int state = WAITING;
        long outSize;
        boolean fits = true;
        boolean asIs;
        boolean fallback;
        String error;
        Bitmap thumb;
        ImageView iv;
        TextView nameTv;
        TextView statusTv;
        TextView badgeTv;
    }

    private final ArrayList<Item> items = new ArrayList<>();
    private final ExecutorService thumbPool = Executors.newSingleThreadExecutor();
    private ExecutorService pool;

    private SharedPreferences prefs;
    private String[] volumes;
    private int preset = Compressor.MEDIUM;
    private boolean useSd;
    private boolean running;
    private int finished;

    private LinearLayout[] presetCards = new LinearLayout[3];
    private TextView[] presetTitles = new TextView[3];
    private TextView[] presetSubs = new TextView[3];
    private TextView presetHint;
    private TextView[] storageChips = new TextView[2];
    private TextView storageHint;
    private TextView countLabel;
    private TextView emptyView;
    private LinearLayout listBox;
    private TextView pickBtn;
    private TextView runBtn;
    private ProgressBar progress;
    private TextView progressText;

    // ------------------------------------------------------------------ lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("kompres", MODE_PRIVATE);
        preset = Math.max(0, Math.min(2, prefs.getInt("preset", Compressor.MEDIUM)));
        volumes = Saver.volumes(this);
        useSd = prefs.getBoolean("sd", false) && volumes[1] != null;

        setContentView(buildUi());
        styleBars();
        refreshChoices();
        refreshButtons();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        thumbPool.shutdownNow();
        if (pool != null) pool.shutdownNow();
    }

    // ------------------------------------------------------------------ UI

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFFF3FAF7);

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setPadding(dp(22), dp(18), dp(22), dp(26));
        GradientDrawable hg = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{TEAL, GREEN});
        float r = dp(28);
        hg.setCornerRadii(new float[]{0, 0, 0, 0, r, r, r, r});
        header.setBackground(hg);
        TextView title = text("Kompres Foto", 28, Color.WHITE, true);
        TextView sub = text("Kecilkan ukuran, kualitas tetap terjaga", 14, 0xE6FFFFFF, false);
        sub.setPadding(0, dp(2), 0, 0);
        header.addView(title);
        header.addView(sub);
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        // Isi yang bisa digulir
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(false);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(16), dp(18), dp(16), dp(16));
        scroll.addView(body, new ViewGroup.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        body.addView(sectionLabel("Target ukuran"));
        LinearLayout presetRow = new LinearLayout(this);
        presetRow.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            card.setPadding(dp(6), dp(14), dp(6), dp(14));
            card.setClickable(true);
            card.setOnClickListener(v -> {
                if (running) return;
                preset = idx;
                prefs.edit().putInt("preset", preset).apply();
                refreshChoices();
            });
            TextView t = text(PRESET_NAME[i], 16, INK, true);
            t.setGravity(Gravity.CENTER);
            TextView s = text(PRESET_SUB[i], 13, MUTED, false);
            s.setGravity(Gravity.CENTER);
            card.addView(t);
            card.addView(s);
            presetCards[i] = card;
            presetTitles[i] = t;
            presetSubs[i] = s;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.leftMargin = i == 0 ? 0 : dp(5);
            lp.rightMargin = i == 2 ? 0 : dp(5);
            presetRow.addView(card, lp);
        }
        body.addView(presetRow);
        presetHint = text("", 12, MUTED, false);
        presetHint.setPadding(dp(4), dp(8), dp(4), 0);
        body.addView(presetHint);

        body.addView(sectionLabel("Simpan di"));
        LinearLayout storageRow = new LinearLayout(this);
        storageRow.setOrientation(LinearLayout.HORIZONTAL);
        String[] storageNames = {"Memori internal", volumes[1] != null ? "Kartu memori" : "Kartu memori (tidak ada)"};
        for (int i = 0; i < 2; i++) {
            final int idx = i;
            TextView chip = text(storageNames[i], 14, INK, true);
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(dp(8), dp(13), dp(8), dp(13));
            chip.setClickable(true);
            chip.setOnClickListener(v -> {
                if (running) return;
                if (idx == 1 && volumes[1] == null) {
                    toast("Kartu memori tidak terdeteksi");
                    return;
                }
                useSd = idx == 1;
                prefs.edit().putBoolean("sd", useSd).apply();
                refreshChoices();
            });
            storageChips[i] = chip;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.leftMargin = i == 0 ? 0 : dp(5);
            lp.rightMargin = i == 1 ? 0 : dp(5);
            storageRow.addView(chip, lp);
        }
        body.addView(storageRow);
        storageHint = text("Hasil masuk galeri, album \"KompresFoto\".", 12, MUTED, false);
        storageHint.setPadding(dp(4), dp(8), dp(4), 0);
        body.addView(storageHint);

        countLabel = sectionLabel("Foto (0/" + MAX_PHOTOS + ")");
        body.addView(countLabel);

        emptyView = text("Belum ada foto\nKetuk Pilih Foto, maksimal " + MAX_PHOTOS + " sekaligus.", 14, MUTED, false);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(16), dp(34), dp(16), dp(34));
        GradientDrawable dash = shape(0xFFFFFFFF, 18, 0);
        dash.setStroke(dp(2), LINE, dp(6), dp(5));
        emptyView.setBackground(dash);
        emptyView.setOnClickListener(v -> pick());
        body.addView(emptyView, new LinearLayout.LayoutParams(-1, -2));

        listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        body.addView(listBox, new LinearLayout.LayoutParams(-1, -2));

        // Bar bawah
        LinearLayout bottom = new LinearLayout(this);
        bottom.setOrientation(LinearLayout.VERTICAL);
        bottom.setBackgroundColor(Color.WHITE);
        bottom.setPadding(dp(14), dp(10), dp(14), dp(12));
        bottom.setElevation(dp(10));

        progressText = text("", 13, MUTED, false);
        progressText.setPadding(dp(2), 0, dp(2), dp(4));
        progressText.setVisibility(View.GONE);
        bottom.addView(progressText);
        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(TEAL));
        progress.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-1, dp(6));
        plp.bottomMargin = dp(10);
        bottom.addView(progress, plp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        pickBtn = pill("Pilih Foto", false);
        pickBtn.setOnClickListener(v -> pick());
        runBtn = pill("Kompres", true);
        runBtn.setOnClickListener(v -> run());
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -2, 1f);
        l1.rightMargin = dp(5);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, -2, 1.3f);
        l2.leftMargin = dp(5);
        btnRow.addView(pickBtn, l1);
        btnRow.addView(runBtn, l2);
        bottom.addView(btnRow);
        root.addView(bottom, new LinearLayout.LayoutParams(-1, -2));

        return root;
    }

    private void styleBars() {
        Window w = getWindow();
        w.setStatusBarColor(TEAL);
        w.setNavigationBarColor(Color.WHITE);
        if (Build.VERSION.SDK_INT >= 30) {
            WindowInsetsController c = w.getInsetsController();
            if (c != null) {
                c.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
            }
        } else {
            w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
    }

    private void refreshChoices() {
        for (int i = 0; i < 3; i++) {
            boolean sel = i == preset;
            presetCards[i].setBackground(ripple(shape(sel ? TEAL : CARD, 16, sel ? TEAL : LINE),
                    sel ? 0x33FFFFFF : 0x180FB5A6));
            presetTitles[i].setTextColor(sel ? Color.WHITE : INK);
            presetSubs[i].setTextColor(sel ? 0xE6FFFFFF : MUTED);
        }
        presetHint.setText(PRESET_HINT[preset]);
        for (int i = 0; i < 2; i++) {
            boolean sel = (i == 1) == useSd;
            boolean missing = i == 1 && volumes[1] == null;
            storageChips[i].setBackground(ripple(shape(sel ? TEAL : CARD, 14, sel ? TEAL : LINE),
                    sel ? 0x33FFFFFF : 0x180FB5A6));
            storageChips[i].setTextColor(sel ? Color.WHITE : INK);
            storageChips[i].setAlpha(missing ? 0.45f : 1f);
        }
    }

    private void refreshButtons() {
        int n = items.size();
        runBtn.setText(n > 0 ? "Kompres " + n + " foto" : "Kompres");
        runBtn.setAlpha(n > 0 && !running ? 1f : 0.45f);
        pickBtn.setAlpha(running ? 0.45f : 1f);
        countLabel.setText("Foto (" + n + "/" + MAX_PHOTOS + ")");
        emptyView.setVisibility(n == 0 ? View.VISIBLE : View.GONE);
    }

    private View buildRow(Item it) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(10), dp(10), dp(14), dp(10));
        row.setBackground(shape(CARD, 16, LINE));
        LinearLayout.LayoutParams rp = new LinearLayout.LayoutParams(-1, -2);
        rp.bottomMargin = dp(8);
        row.setLayoutParams(rp);

        ImageView iv = new ImageView(this);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setBackground(shape(0xFFE3F2EE, 12, 0));
        iv.setClipToOutline(true);
        iv.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        row.addView(iv, new LinearLayout.LayoutParams(dp(56), dp(56)));

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(12), 0, dp(8), 0);
        TextView name = text(it.name, 14, INK, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        TextView status = text("", 12, MUTED, false);
        status.setPadding(0, dp(2), 0, 0);
        col.addView(name);
        col.addView(status);
        row.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView badge = text("", 18, OK, true);
        row.addView(badge);

        it.iv = iv;
        it.nameTv = name;
        it.statusTv = status;
        it.badgeTv = badge;
        refreshRow(it);
        return row;
    }

    private void refreshRow(Item it) {
        String orig = it.size > 0 ? Formatter.formatShortFileSize(this, it.size) : "";
        switch (it.state) {
            case WORKING:
                it.statusTv.setText("Memproses…");
                it.statusTv.setTextColor(TEAL);
                it.badgeTv.setText("");
                break;
            case DONE: {
                String out = Formatter.formatShortFileSize(this, it.outSize);
                String s;
                if (it.asIs) {
                    s = out + " • sudah kecil, disalin apa adanya";
                } else {
                    s = (orig.isEmpty() ? "" : orig + " → ") + out;
                }
                if (!it.fits) s += " • belum sampai target";
                if (it.fallback) s += " • disimpan di internal";
                it.statusTv.setText(s);
                it.statusTv.setTextColor(it.fits && !it.fallback ? OK : WARN);
                it.badgeTv.setText("✓");
                it.badgeTv.setTextColor(it.fits && !it.fallback ? OK : WARN);
                break;
            }
            case FAILED:
                it.statusTv.setText(it.error != null ? it.error : "Gagal");
                it.statusTv.setTextColor(ERR);
                it.badgeTv.setText("✕");
                it.badgeTv.setTextColor(ERR);
                break;
            default:
                it.statusTv.setText(orig.isEmpty() ? "Siap dikompres" : orig);
                it.statusTv.setTextColor(MUTED);
                it.badgeTv.setText("");
        }
    }

    // ------------------------------------------------------------------ memilih foto

    private void pick() {
        if (running) return;
        Intent i;
        if (Build.VERSION.SDK_INT >= 33) {
            i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            i.putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, Math.min(MAX_PHOTOS, MediaStore.getPickImagesMaxLimit()));
        } else {
            i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        }
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            toast("Tidak ada aplikasi galeri untuk memilih foto");
        }
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null) return;
        ArrayList<Uri> uris = new ArrayList<>();
        ClipData cd = data.getClipData();
        if (cd != null) {
            for (int i = 0; i < cd.getItemCount(); i++) {
                Uri u = cd.getItemAt(i).getUri();
                if (u != null) uris.add(u);
            }
        } else if (data.getData() != null) {
            uris.add(data.getData());
        }
        setItems(uris);
    }

    @SuppressWarnings({"deprecation", "unchecked"})
    private void handleIntent(Intent in) {
        if (in == null || running) return;
        String a = in.getAction();
        ArrayList<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND.equals(a)) {
            Uri u = Build.VERSION.SDK_INT >= 33
                    ? in.getParcelableExtra(Intent.EXTRA_STREAM, Uri.class)
                    : (Uri) in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        } else if (Intent.ACTION_SEND_MULTIPLE.equals(a)) {
            ArrayList<Uri> l = Build.VERSION.SDK_INT >= 33
                    ? in.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri.class)
                    : in.<Uri>getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (l != null) uris.addAll(l);
        }
        if (!uris.isEmpty()) {
            setItems(uris);
            // Jangan diproses ulang bila activity dibuat ulang
            in.setAction(Intent.ACTION_MAIN);
        }
    }

    private void setItems(List<Uri> uris) {
        items.clear();
        listBox.removeAllViews();
        if (uris.size() > MAX_PHOTOS) {
            toast("Maksimal " + MAX_PHOTOS + " foto, yang diambil " + MAX_PHOTOS + " pertama");
        }
        int n = Math.min(uris.size(), MAX_PHOTOS);
        for (int i = 0; i < n; i++) {
            Item it = new Item();
            it.uri = uris.get(i);
            Compressor.Info info = Compressor.query(getContentResolver(), it.uri);
            it.name = info.name != null ? info.name : "Foto " + (i + 1);
            it.size = info.size;
            it.mime = info.mime;
            items.add(it);
            listBox.addView(buildRow(it));
        }
        progress.setVisibility(View.GONE);
        progressText.setVisibility(View.GONE);
        refreshButtons();

        final ArrayList<Item> snapshot = new ArrayList<>(items);
        thumbPool.execute(() -> {
            for (Item it : snapshot) {
                final Bitmap t = Compressor.thumbnail(getContentResolver(), it.uri, 192);
                it.thumb = t;
                runOnUiThread(() -> {
                    if (t != null) it.iv.setImageBitmap(t);
                });
            }
        });
    }

    // ------------------------------------------------------------------ kompres

    private void run() {
        if (running) return;
        if (items.isEmpty()) {
            toast("Pilih foto dulu");
            return;
        }
        running = true;
        finished = 0;
        final int p = preset;
        final String volume = useSd && volumes[1] != null ? volumes[1] : volumes[0];
        for (Item it : items) {
            it.state = WAITING;
            it.error = null;
            refreshRow(it);
        }
        progress.setProgress(0);
        progress.setVisibility(View.VISIBLE);
        progressText.setText("Memproses 0/" + items.size());
        progressText.setVisibility(View.VISIBLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        refreshButtons();

        pool = Executors.newFixedThreadPool(2);
        for (Item it : items) {
            pool.execute(() -> process(it, p, volume));
        }
    }

    /** Berjalan di thread latar. */
    private void process(Item it, int p, String volume) {
        runOnUiThread(() -> {
            it.state = WORKING;
            refreshRow(it);
        });
        int state;
        String error = null;
        long outSize = 0;
        boolean fits = true;
        boolean asIs = false;
        boolean fallback = false;
        try {
            Compressor.Result r = Compressor.compress(getContentResolver(), it.uri, p, it.size, it.mime);
            String fileName = outName(it.name);
            try {
                Saver.save(this, r.data, fileName, volume);
            } catch (IOException | RuntimeException e) {
                if (volume.equals(volumes[0])) throw e;
                Saver.save(this, r.data, fileName, volumes[0]);
                fallback = true;
            }
            outSize = r.data.length;
            fits = r.fits;
            asIs = r.copiedAsIs;
            state = DONE;
        } catch (Throwable t) {
            state = FAILED;
            error = t instanceof OutOfMemoryError ? "Foto terlalu besar untuk memori HP"
                    : (t.getMessage() != null ? t.getMessage() : "Gagal");
        }
        final int fState = state;
        final String fError = error;
        final long fOut = outSize;
        final boolean fFits = fits;
        final boolean fAsIs = asIs;
        final boolean fFallback = fallback;
        runOnUiThread(() -> {
            it.state = fState;
            it.error = fError;
            it.outSize = fOut;
            it.fits = fFits;
            it.asIs = fAsIs;
            it.fallback = fFallback;
            refreshRow(it);
            onItemFinished();
        });
    }

    private void onItemFinished() {
        finished++;
        int total = items.size();
        progress.setProgress(total == 0 ? 0 : finished * 100 / total);
        progressText.setText("Memproses " + finished + "/" + total);
        if (finished < total) return;

        running = false;
        if (pool != null) pool.shutdown();
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        int ok = 0;
        long saved = 0;
        for (Item it : items) {
            if (it.state == DONE) {
                ok++;
                if (it.size > it.outSize) saved += it.size - it.outSize;
            }
        }
        progress.setProgress(100);
        String s = "Selesai • " + ok + " dari " + total + " foto tersimpan di galeri";
        if (saved > 0) s += " • hemat " + Formatter.formatShortFileSize(this, saved);
        progressText.setText(s);
        refreshButtons();
    }

    // ------------------------------------------------------------------ helper

    private static String outName(String name) {
        String base = name == null ? "foto" : name;
        int dot = base.lastIndexOf('.');
        if (dot > 0) base = base.substring(0, dot);
        base = base.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (base.isEmpty()) base = "foto";
        return base + "_kompres.jpg";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    private TextView text(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        return t;
    }

    private TextView sectionLabel(String s) {
        TextView t = text(s, 13, MUTED, true);
        t.setAllCaps(false);
        t.setPadding(dp(4), dp(18), dp(4), dp(8));
        return t;
    }

    private GradientDrawable shape(int fill, int radiusDp, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (stroke != 0) g.setStroke(dp(1), stroke);
        return g;
    }

    private Drawable ripple(Drawable bg, int rippleColor) {
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), bg, null);
    }

    private TextView pill(String label, boolean filled) {
        TextView t = text(label, 16, filled ? Color.WHITE : TEAL, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), dp(15), dp(12), dp(15));
        t.setClickable(true);
        Drawable bg;
        if (filled) {
            GradientDrawable g = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, new int[]{TEAL, GREEN});
            g.setCornerRadius(dp(26));
            bg = g;
        } else {
            bg = shape(Color.WHITE, 26, 0);
            ((GradientDrawable) bg).setStroke(dp(2), TEAL);
        }
        t.setBackground(ripple(bg, filled ? 0x33FFFFFF : 0x220FB5A6));
        return t;
    }
}
