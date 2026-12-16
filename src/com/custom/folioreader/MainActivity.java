package com.custom.folioreader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public class MainActivity extends Activity {
    private static final int REQ_OPEN_FILE = 1001;
    private static final int REQ_SAVE_PDF = 1002;
    private static final int REQ_SAVE_IMAGE = 1003;

    private FrameLayout root;
    private LinearLayout libraryView, libFiltersRow;
    private View libFilterIndicator;
    private float lastBookPivotX = -1f, lastBookPivotY = -1f;
    private FrameLayout bookView;
    private FrameLayout canvasView;

    // Library (Apple Books Cover Grid)
    private GridView libGrid;
    private TextView emptyView;
    private String libFilter = "all";
    private final List<DocItem> visibleDocs = new ArrayList<>();
    private final Map<String, Bitmap> thumbCache = new HashMap<>();
    private LibraryAdapter libAdapter;

    // Book Reader
    private BookPageView bookPageView;
    private LinearLayout bookTopBar, bookBotBar;
    private TextView bookTitleTxt, bookPageLbl;
    private Button bookVoiceBtn, bookPrevBtn, bookNextBtn, bookTocBtn, bookBmBtn, bookEditBtn, bookSettingsBtn;
    private VoiceReader voiceReader;
    private boolean langEn = false;
    private boolean appBeige = false;
    private int currentScreen = 0;
    private JSONArray currentChapters;
    private int currentChapterIdx = 0;

    // PDF / Image Reader & Annotator
    private AnnotateView annotateView;
    private LinearLayout canvasTopPill, canvasEditTopPill, canvasReadBotPill, elementBar;
    private Button canvasBmBtn, canvasEditBtn, canvasSettingsBtn, canvasPrevBtn, canvasNextBtn, canvasDoneBtn, canvasSaveEditBtn;
    private HorizontalScrollView canvasBotDock;
    private TextView canvasTitleTxt, canvasEditTitleTxt, pdfPageLbl, canvasLoadingTxt;
    private LinearLayout canvasLoadingOverlay;
    private android.widget.ProgressBar canvasLoadingBar;
    private android.widget.EditText inlineEdit;
    private Button elemFontBtn;
    private boolean updatingInlineEdit = false;
    private final List<Button> toolButtons = new ArrayList<>();
    private final float[] SIZES = {1.5f, 3f, 5f, 8f, 13f};
    private final String[] SIZE_LABELS = {"XXS", "XS", "S", "M", "L"};
    private int sizeIdx = 1;
    private ParcelFileDescriptor pdfPfd;
    private PdfRenderer pdfRenderer;
    private int pdfPageIdx = 0;
    private int openToken = 0;
    private boolean bookCoverIntro = false;
    private final List<DocItem> imageDocs = new ArrayList<>();
    private int imageIdx = 0;
    private boolean canvasHudVisible = false;

    // Active doc
    private File currentFile;
    private String currentDocId;
    private String currentName;
    private String currentKind;
    private File pendingExportFile;
    private SharedPreferences prefs;

    private static class DocItem {
        String fileName, name, kind;
        long sizeKb;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("folio_prefs", MODE_PRIVATE);
        langEn = prefs.getBoolean("lang_en", false);
        VoiceService.langEn = langEn;
        appBeige = prefs.getBoolean("app_beige", false);
        AppleSheet.beigeTheme = appBeige;

        voiceReader = new VoiceReader(this);
        voiceReader.setVoiceId(prefs.getString("tts_voice_id", VoiceReader.VOICE_ONLINE_GOOGLE));
        voiceReader.setVoiceLang(prefs.getString("tts_lang", "auto"));
        voiceReader.setSpeed(prefs.getFloat("tts_speed", 1.0f));
        voiceReader.setPauseMode(prefs.getInt("tts_pause", 0));
        voiceReader.setParagraphMode(prefs.getInt("tts_mode", 0) == 1);
        voiceReader.setListener(new VoiceReader.Listener() {
            @Override
            public void onStateChanged(boolean playing) {
                if (bookVoiceBtn != null) {
                    bookVoiceBtn.setText(playing ? tr("■ Стоп", "■ Stop") : tr("▶ Чтение", "▶ Read"));
                    bookVoiceBtn.setBackground(pillBg(playing ? Color.WHITE : Color.parseColor("#22252C"), 12, Color.argb(40, 255, 255, 255)));
                    bookVoiceBtn.setTextColor(playing ? Color.parseColor("#0E0F12") : Color.WHITE);
                }
                if (playing) {
                    String title = bookTitleTxt != null ? bookTitleTxt.getText().toString() : "Folio Reader";
                    Bitmap coverBmp = currentFile != null ? thumbCache.get(currentFile.getName()) : null;
                    VoiceService.updateNotification(MainActivity.this, title, buildVoiceNotifSubtitle(), true, coverBmp);
                } else {
                    VoiceService.stopService(MainActivity.this);
                }
            }
            @Override
            public void onPageFinished() {
                if (bookPageView != null && currentChapters != null && currentChapterIdx + 1 < currentChapters.length()) {
                    currentChapterIdx++;
                    loadCurrentChapter(0);
                    bookPageView.postDelayed(() -> voiceReader.speak(bookPageView.startChapterSpeechFromCurrentPage()), 380);
                } else {
                    voiceReader.stop();
                    VoiceService.stopService(MainActivity.this);
                }
            }
            @Override
            public void onHighlightRange(int start, int end) {
                if (bookPageView != null) bookPageView.applyChapterHighlight(start, end);
            }
        });
        VoiceService.setCallback(new VoiceService.ControlCallback() {
            @Override public void onNotifPrev() {
                runOnUiThread(() -> {
                    if (bookPageView == null) return;
                    if (bookPageView.getCurrentPage() > 0) {
                        bookPageView.jumpToPage(bookPageView.getCurrentPage() - 1);
                    } else if (currentChapters != null && currentChapterIdx > 0) {
                        currentChapterIdx--;
                        loadCurrentChapter(-1);
                    } else {
                        return;
                    }
                    bookPageView.postDelayed(() -> voiceReader.speak(bookPageView.startChapterSpeechFromCurrentPage()), 180);
                });
            }
            @Override public void onNotifToggle() {
                runOnUiThread(() -> {
                    voiceReader.stop();
                    VoiceService.stopService(MainActivity.this);
                });
            }
            @Override public void onNotifNext() {
                runOnUiThread(() -> {
                    if (bookPageView == null) return;
                    if (bookPageView.hasNextPage()) {
                        bookPageView.jumpToPage(bookPageView.getCurrentPage() + 1);
                    } else if (currentChapters != null && currentChapterIdx + 1 < currentChapters.length()) {
                        currentChapterIdx++;
                        loadCurrentChapter(0);
                    } else {
                        return;
                    }
                    bookPageView.postDelayed(() -> voiceReader.speak(bookPageView.startChapterSpeechFromCurrentPage()), 180);
                });
            }
            @Override public void onNotifStop() {
                runOnUiThread(() -> {
                    voiceReader.stop();
                    VoiceService.stopService(MainActivity.this);
                });
            }
        });

        root = new FrameLayout(this);
        root.setBackgroundColor(appBeige ? Color.parseColor("#F4ECE0") : Color.parseColor("#111216"));

        buildLibraryView();
        buildBookView();
        buildCanvasView();

        root.addView(libraryView);
        root.addView(bookView);
        root.addView(canvasView);
        setContentView(root);

        showScreen(0);
        refreshLibrary();
        handleIncomingIntent(getIntent());
        applyImmersiveFullscreen();
        if (prefs.getBoolean("reopen_settings", false)) {
            prefs.edit().putBoolean("reopen_settings", false).apply();
            root.post(this::showBookSettingsDialog);
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) applyImmersiveFullscreen();
    }

    private String buildVoiceNotifSubtitle() {
        String chTitle = "";
        if (currentChapters != null && currentChapterIdx >= 0 && currentChapterIdx < currentChapters.length()) {
            JSONObject ch = currentChapters.optJSONObject(currentChapterIdx);
            if (ch != null) chTitle = ch.optString("title", "").trim();
        }
        String pg = bookPageLbl != null ? bookPageLbl.getText().toString().trim() : "";
        if (!chTitle.isEmpty() && !pg.isEmpty()) return chTitle + " · " + pg;
        if (!chTitle.isEmpty()) return chTitle;
        return pg;
    }

    private void applyImmersiveFullscreen() {
        try {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        } catch (Exception ignored) {}
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent != null && Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            importAndOpenUri(intent.getData());
            intent.setAction(null);
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    private GradientDrawable pillBg(int fillColor, int radiusDp, int strokeColor) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(fillColor);
        gd.setCornerRadius(dp(radiusDp));
        if (strokeColor != 0) gd.setStroke(dp(1), strokeColor);
        return gd;
    }

    private Button makeBtn(String label, int bg, int fg) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setSingleLine(true);
        b.setSoundEffectsEnabled(false);
        b.setTextColor(fg);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(pillBg(bg, 12, Color.argb(35, 255, 255, 255)));
        b.setPadding(dp(14), dp(8), dp(14), dp(8));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        return b;
    }

    // --- 1. APPLE BOOKS STYLE LIBRARY (NUMBERED LIST) ---
    private void buildLibraryView() {
        libraryView = new LinearLayout(this);
        libraryView.setOrientation(LinearLayout.VERTICAL);
        libraryView.setBackground(new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                appBeige
                        ? new int[]{Color.parseColor("#F6EFE2"), Color.parseColor("#EAE0CE")}
                        : new int[]{Color.parseColor("#0B0D14"), Color.parseColor("#141926")}));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(24), dp(22), dp(24), dp(14));

        TextView title = new TextView(this);
        title.setText(tr("Библиотека", "Library"));
        title.setTextColor(appBeige ? Color.parseColor("#2B2318") : Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button libSetBtn = makeBtn("⚙",
                appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#22252C"),
                appBeige ? Color.parseColor("#2B2318") : Color.WHITE);
        libSetBtn.setOnClickListener(v -> showBookSettingsDialog());
        header.addView(libSetBtn);
        libraryView.addView(header);

        // Filter pills
        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        FrameLayout filterWrap = new FrameLayout(this);
        filterWrap.setPadding(dp(24), dp(2), dp(24), dp(12));
        libFilterIndicator = new View(this);
        filterWrap.addView(libFilterIndicator, new FrameLayout.LayoutParams(0, 0));

        libFiltersRow = new LinearLayout(this);
        libFiltersRow.setOrientation(LinearLayout.HORIZONTAL);
        filterWrap.addView(libFiltersRow, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        rebuildFilterPills();
        filterScroll.addView(filterWrap);
        libraryView.addView(filterScroll);

        // Responsive Apple Books Cover Grid (2 cols on phone, 4-5 cols on tablet)
        libGrid = new GridView(this) {
            @Override
            protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int expandSpec = MeasureSpec.makeMeasureSpec(Integer.MAX_VALUE >> 2, MeasureSpec.AT_MOST);
                super.onMeasure(widthMeasureSpec, expandSpec);
            }
        };
        libGrid.setNumColumns(GridView.AUTO_FIT);
        libGrid.setColumnWidth(dp(146));
        libGrid.setHorizontalSpacing(dp(14));
        libGrid.setVerticalSpacing(dp(18));
        libGrid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        libGrid.setPadding(dp(16), dp(6), dp(16), dp(24));
        libGrid.setClipToPadding(false);
        libAdapter = new LibraryAdapter();
        libGrid.setAdapter(libAdapter);
        libGrid.setOnItemClickListener((p, v, pos, id) -> {
            if (v != null && root != null) {
                int[] loc = new int[2], rLoc = new int[2];
                v.getLocationOnScreen(loc);
                root.getLocationOnScreen(rLoc);
                lastBookPivotX = (loc[0] - rLoc[0]) + v.getWidth() * 0.5f;
                lastBookPivotY = (loc[1] - rLoc[1]) + v.getHeight() * 0.42f;
            }
            openDocItem(visibleDocs.get(pos));
        });
        libGrid.setOnItemLongClickListener((p, v, pos, id) -> {
            DocItem item = visibleDocs.get(pos);
            AppleSheet sheet = new AppleSheet(root, item.name);
            sheet.addActionRow(tr("✎ Переименовать", "✎ Rename"), Color.WHITE, () -> {
                sheet.dismiss();
                showRenameBookSheet(item);
            });
            sheet.addActionRow(tr("▤ Переместить в категорию", "▤ Move to Category"), Color.WHITE, () -> {
                sheet.dismiss();
                showMoveToCategorySheet(item);
            });
            sheet.addActionRow(tr("Удалить из библиотеки", "Delete from Library"), Color.parseColor("#FF453A"), () -> {
                new File(libDir(), item.fileName).delete();
                thumbCache.remove(item.fileName);
                refreshLibrary();
                sheet.dismiss();
            });
            sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#8E8E93"), sheet::dismiss);
            sheet.show();
            return true;
        });
        android.widget.ScrollView libScroll = new android.widget.ScrollView(this);
        libScroll.setFillViewport(true);
        libScroll.setVerticalScrollBarEnabled(false);
        LinearLayout libScrollContent = new LinearLayout(this);
        libScrollContent.setOrientation(LinearLayout.VERTICAL);

        libScrollContent.addView(libGrid, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        emptyView = new TextView(this);
        emptyView.setText(tr("Библиотека пуста\nНажмите «+ Добавить», чтобы добавить книгу, PDF или фото",
                "Library is empty\nTap «+ Add» to add a book, PDF or photo"));
        emptyView.setTextColor(appBeige ? Color.parseColor("#7A6A56") : Color.parseColor("#8E8E93"));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(32), dp(64), dp(32), dp(64));
        emptyView.setVisibility(View.GONE);
        libScrollContent.addView(emptyView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Flexible spacer pushes the Add button to the bottom when list is short/empty,
        // and collapses to 0 when the book list grows taller than the screen!
        View bottomSpacer = new View(this);
        libScrollContent.addView(bottomSpacer, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        Button fabAdd = makeBtn(tr("+ Добавить", "+ Add"),
                appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#22252C"),
                appBeige ? Color.parseColor("#2B2318") : Color.WHITE);
        fabAdd.setBackground(pillBg(
                appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#22252C"),
                16,
                appBeige ? Color.argb(45, 43, 35, 24) : Color.argb(40, 255, 255, 255)));
        fabAdd.setPadding(dp(20), dp(14), dp(20), dp(14));
        fabAdd.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        fabAdd.setOnClickListener(v -> {
            AppleSheet sheet = new AppleSheet(root, tr("Добавить", "Add"));
            sheet.addActionRow(tr("Добавить файл / книгу", "Add File / Book"), Color.WHITE, () -> {
                sheet.dismiss();
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "application/epub+zip",
                        "application/pdf",
                        "text/plain",
                        "application/x-fictionbook+xml",
                        "application/octet-stream",
                        "application/zip",
                        "application/x-cbz",
                        "image/*"
                });
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                startActivityForResult(i, REQ_OPEN_FILE);
            });
            sheet.addActionRow(tr("Создать книгу из фото", "Create Book from Photos"), Color.WHITE, () -> {
                sheet.dismiss();
                pendingBookPhotos.clear();
                showPhotoBookBuilderSheet();
            });
            sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#FF453A"), sheet::dismiss);
            sheet.show();
        });
        LinearLayout.LayoutParams addBotLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        addBotLp.setMargins(dp(20), dp(16), dp(20), dp(24));
        libScrollContent.addView(fabAdd, addBotLp);

        libScroll.addView(libScrollContent, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        libraryView.addView(libScroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private File thumbDir() { File d = new File(getCacheDir(), "thumbs"); if (!d.exists()) d.mkdirs(); return d; }

    private void loadCoverAsync(DocItem item, ImageView iv) {
        Object prevTag = iv.getTag();
        iv.setTag(item.fileName);
        Bitmap cached = thumbCache.get(item.fileName);
        if (cached != null && !cached.isRecycled()) {
            iv.setImageBitmap(cached);
            return;
        }
        if (prevTag != null && !item.fileName.equals(prevTag)) {
            iv.setImageBitmap(null);
        }
        new Thread(() -> {
            Bitmap bmp = getOrBuildCover(item);
            if (bmp != null) {
                thumbCache.put(item.fileName, bmp);
                runOnUiThread(() -> {
                    if (item.fileName.equals(iv.getTag())) iv.setImageBitmap(bmp);
                });
            }
        }).start();
    }

    private Bitmap getOrBuildCover(DocItem item) {
        File src = new File(libDir(), item.fileName);
        if (!src.exists()) return null;

        // Always ensure real book title from metadata is extracted (even if cover thumb is cached)
        if ("book".equals(item.kind)) {
            int sep = item.fileName.indexOf("__");
            String docId = sep >= 0 ? item.fileName.substring(0, sep) : md5Short(item.fileName);
            String rawName = sep >= 0 ? item.fileName.substring(sep + 2) : item.fileName;
            String rawNoExt = rawName.replaceFirst("\\.[^.]+$", "");
            String saved = prefs.getString("title_" + docId, null);
            if (saved == null || saved.isEmpty() || saved.equalsIgnoreCase(rawName) || saved.equalsIgnoreCase(rawNoExt)) {
                String metaTitle = BookParser.extractTitle(src, item.fileName);
                if (metaTitle != null && !metaTitle.isEmpty()) {
                    prefs.edit().putString("title_" + docId, metaTitle).apply();
                    item.name = metaTitle;
                    runOnUiThread(() -> libAdapter.notifyDataSetChanged());
                }
            }
        }

        File tf = new File(thumbDir(), "v3_" + md5Short(item.fileName) + ".jpg");
        if (tf.exists()) {
            Bitmap b = BitmapFactory.decodeFile(tf.getAbsolutePath());
            if (b != null) return b;
        }
        Bitmap out = null;
        try {
            if ("image".equals(item.kind)) {
                out = decodeSampledBitmap(src, 360);
            } else if ("pdf".equals(item.kind)) {
                ParcelFileDescriptor pfd = ParcelFileDescriptor.open(src, ParcelFileDescriptor.MODE_READ_ONLY);
                PdfRenderer pr = new PdfRenderer(pfd);
                if (pr.getPageCount() > 0) {
                    PdfRenderer.Page pg = pr.openPage(0);
                    float sc = 300f / Math.max(1, pg.getWidth());
                    out = Bitmap.createBitmap(Math.max(1, Math.round(pg.getWidth() * sc)),
                            Math.max(1, Math.round(pg.getHeight() * sc)), Bitmap.Config.ARGB_8888);
                    out.eraseColor(Color.WHITE);
                    pg.render(out, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    pg.close();
                }
                pr.close();
                pfd.close();
            } else {
                // Try real embedded cover image first!
                byte[] coverBytes = BookParser.extractCoverBytes(src, item.fileName);
                if (coverBytes != null && coverBytes.length > 100) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.length, opts);
                    int sample = 1;
                    while (opts.outWidth / sample > 400 || opts.outHeight / sample > 560) sample *= 2;
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    out = BitmapFactory.decodeByteArray(coverBytes, 0, coverBytes.length, opts);
                }
                if (out == null) {
                    out = renderBookCoverBitmap(src, item.fileName, item.name);
                }
            }
            if (out == null) {
                out = renderBookCoverBitmap(src, item.fileName, item.name);
            }
            if (out != null) {
                try (FileOutputStream fos = new FileOutputStream(tf)) {
                    out.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                }
            }
        } catch (Exception ignored) {
            if (out == null) {
                try { out = renderBookCoverBitmap(src, item.fileName, item.name); } catch (Exception ignored2) {}
            }
        }
        return out;
    }

    private Bitmap renderBookCoverBitmap(File src, String fileNameWithExt, String displayTitle) {
        int w = 300, h = 420;
        Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        int[][] palettes = {
                {Color.parseColor("#1E3A5F"), Color.parseColor("#0F172A")},
                {Color.parseColor("#5B2135"), Color.parseColor("#2A0E18")},
                {Color.parseColor("#1F4E3D"), Color.parseColor("#0D261D")},
                {Color.parseColor("#4A3525"), Color.parseColor("#241911")},
                {Color.parseColor("#312E6B"), Color.parseColor("#161436")}
        };
        int[] pal = palettes[Math.abs(displayTitle.hashCode()) % palettes.length];
        Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        bg.setShader(new android.graphics.LinearGradient(0, 0, w, h, pal[0], pal[1], android.graphics.Shader.TileMode.CLAMP));
        c.drawRect(0, 0, w, h, bg);

        // Book spine crease on left
        Paint spine = new Paint();
        spine.setColor(Color.argb(65, 0, 0, 0));
        c.drawRect(0, 0, 18, h, spine);
        spine.setColor(Color.argb(40, 255, 255, 255));
        c.drawRect(18, 0, 22, h, spine);

        // Title
        String title = displayTitle.replaceFirst("\\.[^.]+$", "");
        android.text.TextPaint tp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        tp.setColor(Color.parseColor("#F8F3E6"));
        tp.setTextSize(26f);
        tp.setTypeface(Typeface.create(Typeface.SERIF, Typeface.BOLD));
        android.text.StaticLayout tl = android.text.StaticLayout.Builder
                .obtain(title, 0, Math.min(title.length(), 48), tp, w - 52)
                .setMaxLines(3).build();
        c.save();
        c.translate(32, 34);
        tl.draw(c);
        c.restore();

        // Divider line
        Paint line = new Paint();
        line.setColor(Color.argb(90, 248, 243, 230));
        c.drawRect(32, 148, w - 24, 150, line);

        // Real opening text snippet from the book
        String snippet = "";
        try {
            JSONObject book = BookParser.parseBook(src, fileNameWithExt);
            JSONArray chs = book.optJSONArray("chapters");
            if (chs != null && chs.length() > 0) {
                String html = chs.getJSONObject(0).optString("html", "");
                snippet = android.text.Html.fromHtml(html, android.text.Html.FROM_HTML_MODE_LEGACY)
                        .toString().replaceAll("\\s+", " ").trim();
                if (snippet.length() > 160) snippet = snippet.substring(0, 160) + "…";
            }
        } catch (Exception ignored) {}
        if (!snippet.isEmpty()) {
            android.text.TextPaint sp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
            sp.setColor(Color.argb(185, 248, 243, 230));
            sp.setTextSize(15f);
            sp.setTypeface(Typeface.SERIF);
            android.text.StaticLayout sl = android.text.StaticLayout.Builder
                    .obtain(snippet, 0, snippet.length(), sp, w - 52)
                    .setLineSpacing(0f, 1.3f).setMaxLines(8).build();
            c.save();
            c.translate(32, 166);
            sl.draw(c);
            c.restore();
        }
        return bmp;
    }

    private class LibraryAdapter extends BaseAdapter {
        @Override public int getCount() { return visibleDocs.size(); }
        @Override public Object getItem(int i) { return visibleDocs.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            DocItem item = visibleDocs.get(pos);
            LinearLayout card = new LinearLayout(MainActivity.this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(4), dp(4), dp(4), dp(6));

            // Book cover frame (classic tall 1:1.64 book proportions so top/bottom never crop)
            FrameLayout coverBox = new FrameLayout(MainActivity.this) {
                @Override
                protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                    int w = MeasureSpec.getSize(widthMeasureSpec);
                    int h = w > 0 ? Math.round(w * 1.64f) : dp(272);
                    super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
                }
            };
            coverBox.setBackground(pillBg(
                    appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#1E2028"),
                    10,
                    appBeige ? Color.argb(45, 43, 35, 24) : Color.argb(35, 255, 255, 255)));
            coverBox.setClipToOutline(true);
            coverBox.setElevation(dp(6));

            ImageView iv = new ImageView(MainActivity.this);
            iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
            coverBox.addView(iv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            loadCoverAsync(item, iv);

            String fnLow = item.fileName.toLowerCase();
            String ext;
            if (fnLow.endsWith(".epub")) ext = "EPUB";
            else if (fnLow.endsWith(".fb2.zip") || fnLow.endsWith(".fb2")) ext = "FB2";
            else if (fnLow.endsWith(".txt")) ext = "TXT";
            else if (fnLow.endsWith(".pdf")) ext = "PDF";
            else if (fnLow.endsWith(".jpg") || fnLow.endsWith(".jpeg")) ext = "JPG";
            else if (fnLow.endsWith(".png")) ext = "PNG";
            else if (fnLow.endsWith(".webp")) ext = "WEBP";
            else ext = item.kind.toUpperCase();
            int badgeCol = "pdf".equals(item.kind) ? Color.parseColor("#DC2626")
                    : ("image".equals(item.kind) ? Color.parseColor("#0D9488") : Color.parseColor("#4F46E5"));
            TextView badge = new TextView(MainActivity.this);
            badge.setText(ext);
            badge.setTextColor(Color.WHITE);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f);
            badge.setTypeface(Typeface.DEFAULT_BOLD);
            badge.setPadding(dp(6), dp(2), dp(6), dp(2));
            badge.setBackground(pillBg(badgeCol, 6, 0));
            FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.END);
            blp.setMargins(0, 0, dp(6), dp(6));
            coverBox.addView(badge, blp);

            card.addView(coverBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(224)));

            TextView tvName = new TextView(MainActivity.this);
            tvName.setText(item.name.replaceFirst("\\.[^.]+$", ""));
            tvName.setTextColor(appBeige ? Color.parseColor("#2B2318") : Color.WHITE);
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            tvName.setTypeface(Typeface.DEFAULT_BOLD);
            tvName.setMaxLines(2);
            tvName.setPadding(dp(2), dp(8), dp(2), 0);
            card.addView(tvName);

            return card;
        }
    }

    // --- 2. NATIVE 3D BOOK READER (APPLE BOOKS STYLE) ---
    private void buildBookView() {
        bookView = new FrameLayout(this);

        bookPageView = new BookPageView(this);
        bookPageView.setOverlayProvider(pageIdx -> {
            if (currentDocId == null) return null;
            String key = currentDocId + "_ch" + currentChapterIdx + "_p" + pageIdx;
            if (bookOverlayCache.containsKey(key)) return bookOverlayCache.get(key);
            File ov = new File(overlayDir(), key + ".png");
            Bitmap bmp = ov.exists() ? BitmapFactory.decodeFile(ov.getAbsolutePath()) : null;
            bookOverlayCache.put(key, bmp);
            return bmp;
        });
        bookPageView.setListener(new BookPageView.Listener() {
            @Override
            public void onPageChanged(int pageIndex, int totalPages) {
                if (bookPageLbl != null) bookPageLbl.setText((pageIndex + 1) + " / " + totalPages);
                if (bookPrevBtn != null) {
                    boolean prevCh = (pageIndex == 0 && currentChapterIdx > 0);
                    bookPrevBtn.setText(prevCh ? tr("← Пред. глава", "← Prev Ch.") : tr("← Назад", "← Prev"));
                }
                if (bookNextBtn != null) {
                    boolean nextCh = (pageIndex + 1 >= totalPages && currentChapters != null && currentChapterIdx + 1 < currentChapters.length());
                    bookNextBtn.setText(nextCh ? tr("След. глава →", "Next Ch. →") : tr("Вперёд →", "Next →"));
                }
                if (currentDocId != null && !bookCoverIntro) {
                    prefs.edit().putInt("pg_" + currentDocId, pageIndex).putInt("ch_" + currentDocId, currentChapterIdx).apply();
                    bookPageView.setBookmarked(isPageBookmarked(currentChapterIdx, pageIndex));
                }
                if (voiceReader != null && voiceReader.isPlaying()) {
                    String title = bookTitleTxt != null ? bookTitleTxt.getText().toString() : "Folio Reader";
                    Bitmap coverBmp = currentFile != null ? thumbCache.get(currentFile.getName()) : null;
                    VoiceService.updateNotification(MainActivity.this, title, buildVoiceNotifSubtitle(), true, coverBmp);
                }
            }
            @Override
            public void onToggleHud() {
                boolean show = bookTopBar.getVisibility() != View.VISIBLE;
                if (show) {
                    applyBarBlur(bookTopBar, bookPageView, true);
                    applyBarBlur(bookBotBar, bookPageView, false);
                }
                animateHudBar(bookTopBar, show, true);
                animateHudBar(bookBotBar, show, false);
            }
            @Override
            public void onTextSelected(String word, String sentence, String paragraph) {
                showTextActionSheet(word, sentence, paragraph);
            }
            @Override
            public void onChapterBoundary(int dir) {
                if (currentChapters == null || currentChapters.length() == 0) return;
                if (dir > 0 && currentChapterIdx + 1 < currentChapters.length()) {
                    currentChapterIdx++;
                    loadCurrentChapter(0);
                } else if (dir < 0 && currentChapterIdx > 0) {
                    currentChapterIdx--;
                    loadCurrentChapter(-1);
                }
            }
        });
        bookView.addView(bookPageView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Floating Top Bar (Full-width edge-to-edge, Row 1 = Centered Title, Row 2 = Compact Actions)
        bookTopBar = new LinearLayout(this);
        bookTopBar.setOrientation(LinearLayout.VERTICAL);
        bookTopBar.setBackgroundColor(Color.parseColor("#14161C"));
        bookTopBar.setPadding(0, dp(28), 0, dp(8));
        bookTopBar.setElevation(dp(8));

        bookTitleTxt = new TextView(this);
        bookTitleTxt.setVisibility(View.GONE);
        bookTopBar.addView(bookTitleTxt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView bookActScroll = new HorizontalScrollView(this);
        bookActScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout bookTopRow = new LinearLayout(this);
        bookTopRow.setOrientation(LinearLayout.HORIZONTAL);
        bookTopRow.setGravity(Gravity.CENTER_VERTICAL);
        bookTopRow.setPadding(dp(12), 0, dp(12), 0);

        Button back = makeBtn("←", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams bkLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bkLp.rightMargin = dp(8);
        back.setLayoutParams(bkLp);
        back.setOnClickListener(v -> { voiceReader.stop(); showScreen(0); });
        bookTopRow.addView(back);

        bookTocBtn = makeBtn(tr("▤ Главы", "▤ Chapters"), Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams tcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tcLp.rightMargin = dp(8);
        bookTocBtn.setLayoutParams(tcLp);
        bookTocBtn.setOnClickListener(v -> showTocDialog());
        bookTopRow.addView(bookTocBtn);

        bookVoiceBtn = makeBtn(tr("♪ Чтение", "♪ Voice"), Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams vcLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        vcLp.rightMargin = dp(8);
        bookVoiceBtn.setLayoutParams(vcLp);
        bookVoiceBtn.setOnClickListener(v -> {
            if (voiceReader.isPlaying()) voiceReader.stop();
            else voiceReader.speak(bookPageView.startChapterSpeechFromCurrentPage());
        });
        bookTopRow.addView(bookVoiceBtn);

        bookBmBtn = makeBtn(tr("⚑ Закладки", "⚑ Bookmarks"), Color.parseColor("#22252C"), Color.parseColor("#FF453A"));
        LinearLayout.LayoutParams bmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bmLp.rightMargin = dp(8);
        bookBmBtn.setLayoutParams(bmLp);
        bookBmBtn.setOnClickListener(v -> showBookmarksDialog());
        bookTopRow.addView(bookBmBtn);

        bookEditBtn = makeBtn(tr("✎ Редактировать", "✎ Edit"), Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams ebLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ebLp.rightMargin = dp(8);
        bookEditBtn.setLayoutParams(ebLp);
        bookEditBtn.setOnClickListener(v -> { voiceReader.stop(); openBookPageForEdit(); });
        bookTopRow.addView(bookEditBtn);

        bookSettingsBtn = makeBtn(tr("⚙ Настройки", "⚙ Settings"), Color.parseColor("#22252C"), Color.WHITE);
        bookSettingsBtn.setOnClickListener(v -> showBookSettingsDialog());
        bookTopRow.addView(bookSettingsBtn);

        bookActScroll.addView(bookTopRow);
        bookTopBar.addView(bookActScroll);
        bookTopBar.setVisibility(View.GONE);
        bookView.addView(bookTopBar, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Floating Bottom Bar (hidden until summoned)
        bookBotBar = new LinearLayout(this);
        bookBotBar.setOrientation(LinearLayout.HORIZONTAL);
        bookBotBar.setGravity(Gravity.CENTER_VERTICAL);
        bookBotBar.setBackgroundColor(Color.argb(244, 20, 22, 28));
        bookBotBar.setPadding(dp(16), dp(10), dp(16), dp(12));

        FrameLayout bookBotInner = new FrameLayout(this);
        bookPrevBtn = makeBtn(tr("← Назад", "← Prev"), Color.parseColor("#2A2D38"), Color.WHITE);
        bookPrevBtn.setOnClickListener(v -> bookPageView.flipPage(-1));
        bookBotInner.addView(bookPrevBtn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        bookPageLbl = new TextView(this);
        bookPageLbl.setTextColor(Color.WHITE);
        bookPageLbl.setGravity(Gravity.CENTER);
        bookPageLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        bookBotInner.addView(bookPageLbl, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        bookNextBtn = makeBtn(tr("Вперёд →", "Next →"), Color.parseColor("#2A2D38"), Color.WHITE);
        bookNextBtn.setOnClickListener(v -> bookPageView.flipPage(1));
        bookBotInner.addView(bookNextBtn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        bookBotBar.addView(bookBotInner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        bookBotBar.setVisibility(View.GONE);
        bookView.addView(bookBotBar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    private String tr(String ru, String en) {
        return langEn ? en : ru;
    }

    private void showTextActionSheet(String word, String sentence, String paragraph) {
        final String selectedWord = (word != null && !word.trim().isEmpty()) ? word.trim() : "";
        final String selectedSent = (sentence != null && !sentence.trim().isEmpty()) ? sentence.trim() : selectedWord;
        AppleSheet sheet = new AppleSheet(root, tr("Выделенный текст", "Selected Text"));

        TextView preview = new TextView(this);
        preview.setText(selectedWord);
        preview.setTextColor(Color.WHITE);
        preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        preview.setMaxLines(6);
        preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        preview.setPadding(dp(12), dp(10), dp(12), dp(10));
        preview.setBackground(pillBg(Color.argb(170, 24, 26, 34), 12, Color.argb(38, 255, 255, 255)));
        LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        pLp.bottomMargin = dp(10);
        sheet.getContent().addView(preview, pLp);

        TextView transResult = new TextView(this);
        transResult.setTextColor(Color.parseColor("#93C5FD"));
        transResult.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        transResult.setPadding(dp(12), dp(10), dp(12), dp(10));
        transResult.setBackground(pillBg(Color.argb(170, 24, 26, 34), 12, Color.argb(55, 147, 197, 253)));
        transResult.setVisibility(View.GONE);
        LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        trLp.bottomMargin = dp(10);
        sheet.getContent().addView(transResult, trLp);

        final String[] activeText = {selectedWord};

        sheet.addSegmented(
                new String[]{tr("Слово", "Word"), tr("Предложение", "Sentence")},
                0,
                idx -> {
                    activeText[0] = (idx == 0) ? selectedWord : selectedSent;
                    preview.setText(activeText[0]);
                    transResult.setVisibility(View.GONE);
                });

        sheet.addActionRow(tr("Перевести", "Translate"), Color.WHITE, () -> {
            String q = activeText[0];
            String target = prefs.getString("trans_target", "auto");
            transResult.setText(tr("Перевожу...", "Translating..."));
            transResult.setVisibility(View.VISIBLE);
            new Thread(() -> {
                String res = translateOnline(q, target);
                runOnUiThread(() -> transResult.setText(res != null && !res.isEmpty() ? res : tr("Нет соединения", "Offline")));
            }).start();
        });

        sheet.addActionRow(tr("Поиск в интернете", "Web Search"), Color.WHITE, () -> {
            try {
                String url = "https://www.google.com/search?q=" + java.net.URLEncoder.encode(activeText[0], "UTF-8");
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception ignored) {}
            sheet.dismiss();
        });

        sheet.addActionRow(tr("Копировать", "Copy"), Color.WHITE, () -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("Folio", activeText[0]));
            bookPageView.setHighlightRange(-1, -1);
            sheet.dismiss();
        });

        sheet.addActionRow(tr("Закрыть", "Close"), Color.parseColor("#FF453A"), () -> {
            bookPageView.setHighlightRange(-1, -1);
            sheet.dismiss();
        });
        sheet.show();
    }

    private static String translateOnline(String text, String targetLang) {
        java.net.HttpURLConnection conn = null;
        try {
            String tl = targetLang;
            if (tl == null || "auto".equals(tl)) {
                int cyr = 0, lat = 0;
                for (int i = 0; i < Math.min(text.length(), 100); i++) {
                    char c = text.charAt(i);
                    if ((c >= 'А' && c <= 'я') || c == 'ё' || c == 'Ё') cyr++;
                    else if ((c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z')) lat++;
                }
                tl = (cyr > lat) ? "en" : "ru";
            }
            String urlStr = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=" + tl
                    + "&dt=t&q=" + java.net.URLEncoder.encode(text, "UTF-8");
            conn = (java.net.HttpURLConnection) new java.net.URL(urlStr).openConnection();
            conn.setRequestProperty("User-Agent", "Mozilla/5.0");
            conn.setConnectTimeout(6000);
            conn.setReadTimeout(8000);
            if (conn.getResponseCode() != 200) return null;
            java.io.BufferedReader br = new java.io.BufferedReader(new java.io.InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line);
            br.close();
            JSONArray rootArr = new JSONArray(sb.toString());
            JSONArray segs = rootArr.getJSONArray(0);
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < segs.length(); i++) {
                out.append(segs.getJSONArray(i).getString(0));
            }
            return out.toString().trim();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void showTocDialog() {
        if (currentChapters == null || currentChapters.length() == 0) return;
        AppleSheet sheet = new AppleSheet(root, tr("Оглавление", "Chapters"));
        for (int i = 0; i < currentChapters.length(); i++) {
            final int idx = i;
            JSONObject ch = currentChapters.optJSONObject(i);
            String title = (i + 1) + ". " + (ch != null ? ch.optString("title", tr("Глава ", "Chapter ") + (i + 1)) : (tr("Глава ", "Chapter ") + (i + 1)));
            int col = (i == currentChapterIdx) ? Color.parseColor("#0A84FF") : Color.WHITE;
            sheet.addActionRow(title, col, () -> {
                currentChapterIdx = idx;
                loadCurrentChapter(0);
                sheet.dismiss();
            });
        }
        sheet.show();
    }

    private void applyBarBlur(View bar, View sourceView, boolean isTop) {
        if (bar != null) {
            bar.setBackgroundColor(appBeige ? Color.parseColor("#EFE5D4") : Color.parseColor("#14161C"));
            themeBarChildren(bar);
        }
    }

    private void themeBarChildren(View v) {
        if (v instanceof Button) {
            Button b = (Button) v;
            int bg = appBeige ? Color.parseColor("#D8C6AC") : Color.parseColor("#22252C");
            int txt = appBeige ? Color.parseColor("#2B2318") : Color.WHITE;
            int stroke = appBeige ? Color.argb(40, 43, 35, 24) : Color.argb(38, 255, 255, 255);
            b.setBackground(pillBg(bg, 12, stroke));
            b.setTextColor(txt);
        } else if (v instanceof TextView) {
            ((TextView) v).setTextColor(appBeige ? Color.parseColor("#3D2F22") : Color.WHITE);
        } else if (v instanceof ViewGroup) {
            ViewGroup vg = (ViewGroup) v;
            for (int i = 0; i < vg.getChildCount(); i++) {
                themeBarChildren(vg.getChildAt(i));
            }
        }
    }

    private JSONArray getBookmarks() {
        if (currentDocId == null) return new JSONArray();
        try {
            return new JSONArray(prefs.getString("bm_" + currentDocId, "[]"));
        } catch (Exception e) {
            return new JSONArray();
        }
    }

    private void saveBookmarks(JSONArray arr) {
        if (currentDocId == null) return;
        prefs.edit().putString("bm_" + currentDocId, arr.toString()).apply();
    }

    private boolean isPageBookmarked(int ch, int pg) {
        JSONArray arr = getBookmarks();
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o != null && o.optInt("ch", -1) == ch && o.optInt("pg", -1) == pg) return true;
        }
        return false;
    }

    private void showBookmarksDialog() {
        if (currentDocId == null) return;
        final boolean isBook = "book".equals(currentKind);
        final boolean isPdf = "pdf".equals(currentKind);
        final int curCh = isBook ? currentChapterIdx : 0;
        final int curPg = isBook ? (bookPageView != null ? bookPageView.getCurrentPage() : 0) : (isPdf ? pdfPageIdx : 0);
        JSONArray arr = getBookmarks();
        boolean already = isPageBookmarked(curCh, curPg);

        AppleSheet sheet = new AppleSheet(root, tr("Закладки", "Bookmarks"));
        if (already) {
            sheet.addActionRow(tr("✕ Убрать закладку с этой страницы", "✕ Remove Bookmark Here"), Color.parseColor("#FF453A"), () -> {
                JSONArray next = new JSONArray();
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o != null && !(o.optInt("ch", -1) == curCh && o.optInt("pg", -1) == curPg)) next.put(o);
                }
                saveBookmarks(next);
                if (isBook && bookPageView != null) bookPageView.setBookmarked(false);
                else if (annotateView != null) annotateView.setBookmarked(false);
                sheet.dismiss();
            });
        } else if (arr.length() < 10) {
            sheet.addActionRow(tr("⚑ Поставить закладку", "⚑ Add Bookmark"), Color.parseColor("#FF453A"), () -> {
                try {
                    JSONObject o = new JSONObject();
                    o.put("ch", curCh);
                    o.put("pg", curPg);
                    arr.put(o);
                    saveBookmarks(arr);
                    if (isBook && bookPageView != null) bookPageView.setBookmarked(true);
                    else if (annotateView != null) annotateView.setBookmarked(true);
                } catch (Exception ignored) {}
                sheet.dismiss();
            });
        }

        if (arr.length() > 0) {
            sheet.addSectionLabel(tr("Сохранённые (до 10)", "Saved (up to 10)"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                final int bCh = o.optInt("ch", 0);
                final int bPg = o.optInt("pg", 0);
                String loc = isBook
                        ? (tr("Гл. ", "Ch. ") + (bCh + 1) + ", " + tr("Стр. ", "P. ") + (bPg + 1))
                        : (tr("Стр. ", "P. ") + (bPg + 1));
                String label = "⚑ " + tr("Закладка ", "Bookmark ") + (i + 1) + "  ·  " + loc;
                boolean isHere = (bCh == curCh && bPg == curPg);
                sheet.addActionRow(label, isHere ? Color.parseColor("#FF453A") : Color.WHITE, () -> {
                    if (isBook) {
                        currentChapterIdx = bCh;
                        loadCurrentChapter(bPg);
                    } else if (isPdf && pdfRenderer != null && bPg >= 0 && bPg < pdfRenderer.getPageCount()) {
                        saveCurrentOverlay();
                        pdfPageIdx = bPg;
                        renderCurrentPdfPage();
                    }
                    sheet.dismiss();
                });
            }
        }
        sheet.show();
    }

    private void loadCurrentChapter(int page) {
        if (currentChapters == null || currentChapterIdx < 0 || currentChapterIdx >= currentChapters.length()) return;
        boolean hasNext = currentChapterIdx + 1 < currentChapters.length();
        bookPageView.setChapterBounds(currentChapterIdx > 0, hasNext);
        JSONObject prevCh = currentChapterIdx > 0 ? currentChapters.optJSONObject(currentChapterIdx - 1) : null;
        bookPageView.setPrevChapterIsCover(prevCh != null && prevCh.optBoolean("isCover", false));
        if (hasNext) {
            JSONObject nextCh = currentChapters.optJSONObject(currentChapterIdx + 1);
            bookPageView.setNextChapterPreviewHtml(nextCh != null ? nextCh.optString("html", "") : "");
        } else {
            bookPageView.setNextChapterPreviewHtml(null);
        }
        JSONObject ch = currentChapters.optJSONObject(currentChapterIdx);
        if (ch != null && ch.optBoolean("isCover", false)) {
            String title = (bookTitleTxt != null && bookTitleTxt.getText() != null) ? bookTitleTxt.getText().toString() : "";
            bookPageView.setCoverPage(null, title);
            File f = currentFile;
            if (f != null && f.exists()) {
                new Thread(() -> {
                    byte[] cb = BookParser.extractCoverBytes(f, f.getName());
                    Bitmap bmp = null;
                    if (cb != null && cb.length > 100) {
                        bmp = BitmapFactory.decodeByteArray(cb, 0, cb.length);
                    }
                    Bitmap finalBmp = bmp;
                    runOnUiThread(() -> {
                        if (currentChapters != null && currentChapterIdx >= 0 && currentChapterIdx < currentChapters.length()) {
                            JSONObject cur = currentChapters.optJSONObject(currentChapterIdx);
                            if (cur != null && cur.optBoolean("isCover", false)) {
                                bookPageView.setCoverPage(finalBmp, title);
                            }
                        }
                    });
                }).start();
            }
            return;
        }
        bookPageView.setHtmlContent(ch != null ? ch.optString("html", "") : "", page);
    }

    private void showBookSettingsDialog() {
        showBookSettingsDialog(false, 0);
    }

    private void showBookSettingsDialog(boolean immediate, int scrollY) {
        AppleSheet sheet = new AppleSheet(root, tr("Настройки", "Settings"));

        // 1. Страница и шрифт (Page & Font)
        sheet.beginSection(tr("Страница и шрифт", "Page & Font"));
        LinearLayout fontRow = new LinearLayout(this);
        fontRow.setOrientation(LinearLayout.HORIZONTAL);
        int fontBtnBg = appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#232632");
        int fontBtnTxt = appBeige ? Color.parseColor("#2B2318") : Color.WHITE;
        Button fm = makeBtn("A−", fontBtnBg, fontBtnTxt);
        fm.setOnClickListener(v -> bookPageView.changeFontSize(-2f));
        Button fp = makeBtn("A+", fontBtnBg, fontBtnTxt);
        fp.setOnClickListener(v -> bookPageView.changeFontSize(2f));
        LinearLayout.LayoutParams lp1 = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp1.rightMargin = dp(8);
        fontRow.addView(fm, lp1);
        fontRow.addView(fp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        LinearLayout.LayoutParams frLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        frLp.bottomMargin = dp(8);
        sheet.getContent().addView(fontRow, frLp);

        sheet.addSegmented(new String[]{"Serif", "Sans"}, bookPageView.isSerif() ? 0 : 1,
                idx -> bookPageView.setSerif(idx == 0));

        sheet.addSegmented(
                new String[]{tr("Бумага", "Paper"), tr("Белая", "White"), tr("Ночь", "Night")},
                bookPageView.getThemeIdx(),
                idx -> bookPageView.setTheme(idx));
        sheet.endSection();

        // 2. Голосовое чтение (Voice Reading)
        sheet.beginSection(tr("Голосовое чтение", "Voice Reading"));
        boolean isOnline = voiceReader.isOnlineVoice();
        sheet.addSegmented(
                new String[]{tr("Онлайн", "Online"), tr("Системный TTS", "System TTS")},
                isOnline ? 0 : 1,
                idx -> {
                    String vid = (idx == 0) ? VoiceReader.VOICE_ONLINE_GOOGLE : "system_default";
                    voiceReader.setVoiceId(vid);
                    prefs.edit().putString("tts_voice_id", vid).apply();
                });

        float[] speeds = {0.8f, 1.0f, 1.25f, 1.5f};
        int spdIdx = 1;
        for (int i = 0; i < speeds.length; i++) if (Math.abs(speeds[i] - voiceReader.getSpeed()) < 0.05f) spdIdx = i;
        sheet.addSegmented(new String[]{"0.8×", "1.0×", "1.25×", "1.5×"}, spdIdx, idx -> {
            voiceReader.setSpeed(speeds[idx]);
            prefs.edit().putFloat("tts_speed", speeds[idx]).apply();
        });

        sheet.addSegmented(
                new String[]{tr("По предложениям", "By Sentence"), tr("По абзацам", "By Paragraph")},
                voiceReader.isParagraphMode() ? 1 : 0,
                idx -> {
                    voiceReader.setParagraphMode(idx == 1);
                    prefs.edit().putInt("tts_mode", idx).apply();
                });

        sheet.addSegmented(
                new String[]{tr("Слитно", "Seamless"), tr("Короткая", "Short"), tr("Обычная", "Normal")},
                voiceReader.getPauseMode(),
                idx -> {
                    voiceReader.setPauseMode(idx);
                    prefs.edit().putInt("tts_pause", idx).apply();
                });

        TextView[] voiceLangRowRef = new TextView[1];
        voiceLangRowRef[0] = sheet.addActionRow(
                tr("Язык чтения: ", "Reading Language: ") + langNameFor(prefs.getString("tts_lang", "auto")) + "  ›",
                Color.WHITE, () -> showLangPickerSheet(tr("Язык чтения", "Reading Language"), "tts_lang", true, code -> {
                    if (voiceLangRowRef[0] != null) {
                        voiceLangRowRef[0].setText(tr("Язык чтения: ", "Reading Language: ") + langNameFor(code) + "  ›");
                    }
                }));

        sheet.addActionRow(tr("Системные голоса  ›", "System Voices  ›"), Color.parseColor("#D1D5DB"), () -> {
            sheet.dismiss();
            try { startActivity(new Intent("com.android.settings.TTS_SETTINGS")); } catch (Exception ignored) {}
        });
        sheet.endSection();

        // 3. Перевод (Translation)
        sheet.beginSection(tr("Перевод", "Translation"));
        TextView[] transLangRowRef = new TextView[1];
        transLangRowRef[0] = sheet.addActionRow(
                tr("Язык перевода: ", "Translate to: ") + langNameFor(prefs.getString("trans_target", "auto")) + "  ›",
                Color.WHITE, () -> showLangPickerSheet(tr("Язык перевода", "Translate to"), "trans_target", false, code -> {
                    if (transLangRowRef[0] != null) {
                        transLangRowRef[0].setText(tr("Язык перевода: ", "Translate to: ") + langNameFor(code) + "  ›");
                    }
                }));
        sheet.endSection();

        // 4. Оформление и язык приложения (App Appearance & Language)
        sheet.beginSection(tr("Оформление и язык", "Appearance & Language"));
        sheet.addSegmented(
                new String[]{tr("Тёмная", "Dark"), tr("Бежевая", "Beige")},
                appBeige ? 1 : 0,
                idx -> {
                    boolean wantBeige = (idx == 1);
                    if (wantBeige != appBeige) {
                        int curScroll = sheet.getScrollY();
                        appBeige = wantBeige;
                        prefs.edit().putBoolean("app_beige", appBeige).apply();
                        root.postDelayed(() -> applyThemeAndLangInPlace(sheet, curScroll), 210);
                    }
                });

        sheet.addActionRow(
                tr("Язык интерфейса: ", "Interface Language: ") + (langEn ? "English" : "Русский") + "  ›",
                Color.WHITE, () -> showInterfaceLangPickerSheet(sheet));
        sheet.endSection();

        sheet.addActionRow(tr("Закрыть", "Close"), Color.parseColor("#FF453A"), sheet::dismiss);

        if (immediate) sheet.showImmediate();
        else sheet.show();
        if (scrollY > 0) sheet.scrollToY(scrollY);
    }

    private void applyThemeAndLangInPlace(AppleSheet currentSheet, int savedScrollY) {
        AppleSheet.beigeTheme = appBeige;
        root.setBackgroundColor(appBeige ? Color.parseColor("#F4ECE0") : Color.parseColor("#111216"));
        if (libraryView != null) {
            root.removeView(libraryView);
        }
        buildLibraryView();
        root.addView(libraryView, 0);
        libraryView.setVisibility(currentScreen == 0 ? View.VISIBLE : View.GONE);
        refreshLibrary();
        if (bookTopBar != null) applyBarBlur(bookTopBar, bookPageView, true);
        if (bookBotBar != null) applyBarBlur(bookBotBar, bookPageView, false);
        if (canvasTopPill != null) applyBarBlur(canvasTopPill, annotateView, true);
        if (canvasReadBotPill != null) applyBarBlur(canvasReadBotPill, annotateView, false);
        if (canvasEditTopPill != null) applyBarBlur(canvasEditTopPill, annotateView, true);
        if (canvasBotDock != null) applyBarBlur(canvasBotDock, annotateView, false);
        refreshReaderLocalization();
        if (currentSheet != null) {
            currentSheet.dismissImmediate();
            showBookSettingsDialog(true, savedScrollY);
        }
    }

    private void refreshReaderLocalization() {
        VoiceService.langEn = langEn;
        if (voiceReader != null && voiceReader.isPlaying()) {
            String title = bookTitleTxt != null ? bookTitleTxt.getText().toString() : "Folio Reader";
            Bitmap coverBmp = currentFile != null ? thumbCache.get(currentFile.getName()) : null;
            VoiceService.updateNotification(this, title, buildVoiceNotifSubtitle(), true, coverBmp);
        }
        if (bookTocBtn != null) bookTocBtn.setText(tr("▤ Главы", "▤ Chapters"));
        if (bookVoiceBtn != null) {
            boolean playing = voiceReader != null && voiceReader.isPlaying();
            bookVoiceBtn.setText(playing ? tr("■ Стоп", "■ Stop") : tr("♪ Чтение", "♪ Voice"));
        }
        if (bookBmBtn != null) bookBmBtn.setText(tr("⚑ Закладки", "⚑ Bookmarks"));
        if (bookEditBtn != null) bookEditBtn.setText(tr("✎ Редактировать", "✎ Edit"));
        if (bookSettingsBtn != null) bookSettingsBtn.setText(tr("⚙ Настройки", "⚙ Settings"));
        if (bookPrevBtn != null && bookPageView != null) {
            boolean prevCh = (bookPageView.getCurrentPage() == 0 && currentChapterIdx > 0);
            bookPrevBtn.setText(prevCh ? tr("← Пред. глава", "← Prev Ch.") : tr("← Назад", "← Prev"));
        }
        if (bookNextBtn != null && bookPageView != null) {
            boolean nextCh = (!bookPageView.hasNextPage() && currentChapters != null && currentChapterIdx + 1 < currentChapters.length());
            bookNextBtn.setText(nextCh ? tr("След. глава →", "Next Ch. →") : tr("Вперёд →", "Next →"));
        }
        if (canvasBmBtn != null) canvasBmBtn.setText(tr("⚑ Закладки", "⚑ Bookmarks"));
        if (canvasEditBtn != null) canvasEditBtn.setText(tr("✎ Редактировать", "✎ Edit"));
        if (canvasSettingsBtn != null) canvasSettingsBtn.setText(tr("⚙ Настройки", "⚙ Settings"));
        if (canvasPrevBtn != null) canvasPrevBtn.setText(tr("← Назад", "← Prev"));
        if (canvasNextBtn != null) canvasNextBtn.setText(tr("Вперёд →", "Next →"));
        if (canvasDoneBtn != null) canvasDoneBtn.setText(tr("✓ Готово", "✓ Done"));
        if (canvasSaveEditBtn != null) canvasSaveEditBtn.setText(tr("↗ Экспорт", "↗ Export"));
        if (inlineEdit != null) inlineEdit.setHint(tr("Введите текст...", "Type text..."));
    }

    private void showInterfaceLangPickerSheet(AppleSheet settingsSheet) {
        AppleSheet picker = new AppleSheet(root, tr("Язык интерфейса", "Interface Language"));
        String[][] langs = {
                {"ru", "Русский"},
                {"en", "English"}
        };
        for (String[] pair : langs) {
            boolean isEn = "en".equals(pair[0]);
            boolean active = (isEn == langEn);
            picker.addActionRow((active ? "✓  " : "    ") + pair[1],
                    active ? Color.parseColor("#0A84FF") : Color.WHITE, () -> {
                        if (isEn != langEn) {
                            int curScroll = settingsSheet.getScrollY();
                            langEn = isEn;
                            prefs.edit().putBoolean("lang_en", langEn).apply();
                            picker.dismissImmediate();
                            applyThemeAndLangInPlace(settingsSheet, curScroll);
                        } else {
                            picker.dismiss();
                        }
                    });
        }
        picker.show();
    }

    private static final String[][] SUPPORTED_LANGS = {
            {"auto", "Авто"},
            {"ru", "Русский"},
            {"uk", "Українська"},
            {"en", "English"},
            {"de", "Deutsch"},
            {"fr", "Français"},
            {"es", "Español"},
            {"it", "Italiano"},
            {"pl", "Polski"},
            {"pt", "Português"},
            {"tr", "Türkçe"},
            {"nl", "Nederlands"},
            {"cs", "Čeština"},
            {"ja", "日本語"},
            {"ko", "한국어"},
            {"zh-CN", "中文"},
            {"ar", "العربية"},
            {"hi", "हिन्दी"}
    };

    private String langNameFor(String code) {
        if ("auto".equals(code)) return tr("Авто", "Auto");
        for (String[] pair : SUPPORTED_LANGS) {
            if (pair[0].equals(code)) return pair[1];
        }
        return tr("Авто", "Auto");
    }

    private void showLangPickerSheet(String title, String prefKey, boolean isVoice) {
        showLangPickerSheet(title, prefKey, isVoice, null);
    }

    private void showLangPickerSheet(String title, String prefKey, boolean isVoice, java.util.function.Consumer<String> onPicked) {
        AppleSheet sheet = new AppleSheet(root, title);
        String cur = prefs.getString(prefKey, "auto");
        int actBg = appBeige ? Color.parseColor("#A68665") : Color.WHITE;
        int actTxt = appBeige ? Color.parseColor("#FFFDF8") : Color.parseColor("#0E0F12");
        int inactBg = appBeige ? Color.parseColor("#E7DAC5") : Color.parseColor("#22252C");
        int inactTxt = appBeige ? Color.parseColor("#2B2318") : Color.WHITE;
        for (int i = 0; i < SUPPORTED_LANGS.length; i += 2) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 2; c++) {
                if (i + c >= SUPPORTED_LANGS.length) break;
                final String code = SUPPORTED_LANGS[i + c][0];
                final String name = "auto".equals(code) ? tr("Авто", "Auto") : SUPPORTED_LANGS[i + c][1];
                boolean active = code.equals(cur);
                Button b = makeBtn((active ? "✓ " : "") + name,
                        active ? actBg : inactBg,
                        active ? actTxt : inactTxt);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                if (c == 0) lp.rightMargin = dp(8);
                b.setLayoutParams(lp);
                b.setOnClickListener(v -> {
                    prefs.edit().putString(prefKey, code).apply();
                    if (isVoice && voiceReader != null) voiceReader.setVoiceLang(code);
                    if (onPicked != null) onPicked.accept(code);
                    sheet.dismiss();
                });
                row.addView(b);
            }
            LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rLp.bottomMargin = dp(8);
            sheet.getContent().addView(row, rLp);
        }
        sheet.show();
    }

    private void showVoicePickerSheet() {
        AppleSheet sheet = new AppleSheet(root, tr("Выбор голоса", "Choose Voice"));
        String curId = voiceReader.getVoiceId();
        for (VoiceReader.VoiceOption vo : voiceReader.getAvailableVoices(langEn)) {
            boolean active = vo.id.equals(curId);
            String label = (active ? "✓  " : "") + vo.label;
            sheet.addActionRow(label, active ? Color.WHITE : Color.parseColor("#A1A1AA"), () -> {
                voiceReader.setVoiceId(vo.id);
                prefs.edit().putString("tts_voice_id", vo.id).apply();
                sheet.dismiss();
                if (voiceReader.isPlaying() && bookPageView != null) {
                    voiceReader.speak(bookPageView.getCurrentPageText());
                }
            });
        }
        sheet.show();
    }

    private void showRenameBookSheet(DocItem item) {
        AppleSheet sheet = new AppleSheet(root, tr("Переименовать", "Rename"));
        android.widget.EditText et = new android.widget.EditText(this);
        et.setText(item.name.replaceFirst("\\.[^.]+$", ""));
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(Color.parseColor("#8E8E93"));
        et.setSingleLine(true);
        et.setBackground(pillBg(Color.parseColor("#22252C"), 12, Color.argb(40, 255, 255, 255)));
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        sheet.getContent().addView(et, lp);

        sheet.addActionRow(tr("Сохранить название", "Save Title"), Color.WHITE, () -> {
            String nt = et.getText().toString().trim();
            if (!nt.isEmpty()) {
                int sep = item.fileName.indexOf("__");
                String docId = sep >= 0 ? item.fileName.substring(0, sep) : md5Short(item.fileName);
                prefs.edit().putString("title_" + docId, nt).apply();
                thumbCache.remove(item.fileName);
                new File(thumbDir(), md5Short(item.fileName) + ".jpg").delete();
                refreshLibrary();
            }
            sheet.dismiss();
        });
        sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#8E8E93"), sheet::dismiss);
        sheet.show();
    }

    private void openBookPageForEdit() {
        Bitmap pageBmp = bookPageView.captureCleanPage();
        if (pageBmp == null) return;
        String key = "ch" + currentChapterIdx + "_p" + bookPageView.getCurrentPage();
        File ovFile = new File(overlayDir(), currentDocId + "_" + key + ".png");
        Bitmap ov = ovFile.exists() ? BitmapFactory.decodeFile(ovFile.getAbsolutePath()) : null;
        canvasTitleTxt.setText(currentName);
        showScreen(2);
        annotateView.setPageBitmaps(pageBmp, ov);
        setCanvasEditMode(true);
    }

    // --- 3. FULLSCREEN PDF & PHOTO READER + ON-DEMAND EDIT MODE ---
    private void buildCanvasView() {
        canvasView = new FrameLayout(this);
        canvasView.setBackgroundColor(Color.parseColor("#111216"));

        annotateView = new AnnotateView(this);
        annotateView.setOnModifiedListener(this::scheduleSaveOverlay);
        annotateView.setPageListener(new AnnotateView.PageListener() {
            @Override
            public void onToggleHud() {
                if (annotateView.isEditMode()) return;
                canvasHudVisible = !canvasHudVisible;
                updateCanvasBars();
            }
            @Override
            public boolean canFlip(int dir) {
                if ("pdf".equals(currentKind) && pdfRenderer != null) {
                    int n = pdfPageIdx + dir;
                    return n >= 0 && n < pdfRenderer.getPageCount();
                }
                return false;
            }
            @Override
            public Bitmap getAdjacentPageBitmap(int dir) {
                return renderAdjacentComposite(dir);
            }
            @Override
            public void onFlipCompleted(int dir) {
                if ("pdf".equals(currentKind)) stepPdf(dir);
            }
        });
        canvasView.addView(annotateView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Reading Mode Top HUD (Full-width edge-to-edge, Row 1 = Centered Title, Row 2 = Compact Actions)
        canvasTopPill = new LinearLayout(this);
        canvasTopPill.setOrientation(LinearLayout.VERTICAL);
        canvasTopPill.setBackgroundColor(Color.parseColor("#14161C"));
        canvasTopPill.setPadding(0, dp(28), 0, dp(8));
        canvasTopPill.setElevation(dp(8));

        canvasTitleTxt = new TextView(this);
        canvasTitleTxt.setVisibility(View.GONE);
        canvasTopPill.addView(canvasTitleTxt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView readActScroll = new HorizontalScrollView(this);
        readActScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout readTopRow = new LinearLayout(this);
        readTopRow.setOrientation(LinearLayout.HORIZONTAL);
        readTopRow.setGravity(Gravity.CENTER_VERTICAL);
        readTopRow.setPadding(dp(12), 0, dp(12), 0);

        Button back = makeBtn("←", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bLp.rightMargin = dp(8);
        back.setLayoutParams(bLp);
        back.setOnClickListener(v -> { saveCurrentOverlay(); showScreen(0); });
        readTopRow.addView(back);

        canvasBmBtn = makeBtn(tr("⚑ Закладки", "⚑ Bookmarks"), Color.parseColor("#22252C"), Color.parseColor("#FF453A"));
        LinearLayout.LayoutParams cbmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        cbmLp.rightMargin = dp(8);
        canvasBmBtn.setLayoutParams(cbmLp);
        canvasBmBtn.setOnClickListener(v -> showBookmarksDialog());
        readTopRow.addView(canvasBmBtn);

        canvasEditBtn = makeBtn(tr("✎ Редактировать", "✎ Edit"), Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        editLp.rightMargin = dp(8);
        canvasEditBtn.setLayoutParams(editLp);
        canvasEditBtn.setOnClickListener(v -> setCanvasEditMode(true));
        readTopRow.addView(canvasEditBtn);

        canvasSettingsBtn = makeBtn(tr("⚙ Настройки", "⚙ Settings"), Color.parseColor("#22252C"), Color.WHITE);
        canvasSettingsBtn.setOnClickListener(v -> showBookSettingsDialog());
        readTopRow.addView(canvasSettingsBtn);

        readActScroll.addView(readTopRow);
        canvasTopPill.addView(readActScroll);
        canvasTopPill.setVisibility(View.GONE);
        canvasView.addView(canvasTopPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Reading Mode Bottom Page Bar (Full-width edge-to-edge, hidden by default until tapped)
        canvasReadBotPill = new LinearLayout(this);
        canvasReadBotPill.setOrientation(LinearLayout.HORIZONTAL);
        canvasReadBotPill.setGravity(Gravity.CENTER_VERTICAL);
        canvasReadBotPill.setBackgroundColor(Color.argb(244, 20, 22, 28));
        canvasReadBotPill.setPadding(dp(16), dp(10), dp(16), dp(12));
        canvasReadBotPill.setElevation(dp(8));

        FrameLayout pdfBotInner = new FrameLayout(this);
        canvasPrevBtn = makeBtn(tr("← Назад", "← Prev"), Color.parseColor("#2A2D38"), Color.WHITE);
        canvasPrevBtn.setOnClickListener(v -> annotateView.flipPageAnimated(-1));
        pdfBotInner.addView(canvasPrevBtn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.START | Gravity.CENTER_VERTICAL));

        pdfPageLbl = new TextView(this);
        pdfPageLbl.setTextColor(Color.WHITE);
        pdfPageLbl.setGravity(Gravity.CENTER);
        pdfPageLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        pdfBotInner.addView(pdfPageLbl, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        canvasNextBtn = makeBtn(tr("Вперёд →", "Next →"), Color.parseColor("#2A2D38"), Color.WHITE);
        canvasNextBtn.setOnClickListener(v -> annotateView.flipPageAnimated(1));
        pdfBotInner.addView(canvasNextBtn, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.END | Gravity.CENTER_VERTICAL));

        canvasReadBotPill.addView(pdfBotInner, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        canvasReadBotPill.setVisibility(View.GONE);
        canvasView.addView(canvasReadBotPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // Edit Mode Top Bar (Full-width edge-to-edge, no filename title)
        canvasEditTopPill = new LinearLayout(this);
        canvasEditTopPill.setOrientation(LinearLayout.VERTICAL);
        canvasEditTopPill.setBackgroundColor(Color.argb(244, 20, 22, 28));
        canvasEditTopPill.setPadding(dp(10), dp(28), dp(10), dp(8));
        canvasEditTopPill.setElevation(dp(8));

        canvasEditTitleTxt = new TextView(this);
        canvasEditTitleTxt.setVisibility(View.GONE);
        canvasEditTopPill.addView(canvasEditTitleTxt, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        HorizontalScrollView editActScroll = new HorizontalScrollView(this);
        editActScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout editTopRow = new LinearLayout(this);
        editTopRow.setOrientation(LinearLayout.HORIZONTAL);
        editTopRow.setGravity(Gravity.CENTER_VERTICAL);

        canvasDoneBtn = makeBtn(tr("✓ Готово", "✓ Done"), Color.WHITE, Color.parseColor("#0E0F12"));
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        dLp.rightMargin = dp(6);
        canvasDoneBtn.setLayoutParams(dLp);
        canvasDoneBtn.setOnClickListener(v -> {
            saveCurrentOverlay();
            if ("book".equals(currentKind)) showScreen(1);
            else setCanvasEditMode(false);
        });
        editTopRow.addView(canvasDoneBtn);

        Button undoBtn = makeBtn("↩", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams uLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        uLp.rightMargin = dp(6);
        undoBtn.setLayoutParams(uLp);
        undoBtn.setOnClickListener(v -> annotateView.undo());
        editTopRow.addView(undoBtn);

        Button redoBtn = makeBtn("↪", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rLp.rightMargin = dp(6);
        redoBtn.setLayoutParams(rLp);
        redoBtn.setOnClickListener(v -> annotateView.redo());
        editTopRow.addView(redoBtn);

        Button zm = makeBtn("−", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams zmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        zmLp.rightMargin = dp(6);
        zm.setLayoutParams(zmLp);
        zm.setOnClickListener(v -> annotateView.setZoom(annotateView.getZoom() - 0.25f));
        editTopRow.addView(zm);

        Button zp = makeBtn("+", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams zpLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        zpLp.rightMargin = dp(6);
        zp.setLayoutParams(zpLp);
        zp.setOnClickListener(v -> annotateView.setZoom(annotateView.getZoom() + 0.25f));
        editTopRow.addView(zp);

        canvasSaveEditBtn = makeBtn(tr("↗ Экспорт", "↗ Export"), Color.parseColor("#22252C"), Color.WHITE);
        canvasSaveEditBtn.setOnClickListener(v -> showSaveDialog());
        editTopRow.addView(canvasSaveEditBtn);

        editActScroll.addView(editTopRow);
        canvasEditTopPill.addView(editActScroll);

        // Row 3 (shown ONLY when a text or stamp element is selected — live inline editing above keyboard!)
        elementBar = new LinearLayout(this);
        elementBar.setOrientation(LinearLayout.VERTICAL);
        elementBar.setPadding(0, dp(8), 0, 0);

        inlineEdit = new android.widget.EditText(this);
        inlineEdit.setHint(tr("Введите текст...", "Type text..."));
        inlineEdit.setHintTextColor(Color.parseColor("#8E8E93"));
        inlineEdit.setTextColor(Color.WHITE);
        inlineEdit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        inlineEdit.setSingleLine(true);
        inlineEdit.setBackground(pillBg(Color.parseColor("#22252C"), 10, Color.argb(45, 255, 255, 255)));
        inlineEdit.setPadding(dp(12), dp(8), dp(12), dp(8));
        inlineEdit.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                if (!updatingInlineEdit) annotateView.updateSelectedText(s.toString());
            }
            @Override public void afterTextChanged(android.text.Editable s) {}
        });
        LinearLayout.LayoutParams ieLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ieLp.bottomMargin = dp(6);
        elementBar.addView(inlineEdit, ieLp);

        HorizontalScrollView elemPropScroll = new HorizontalScrollView(this);
        elemPropScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout elemProps = new LinearLayout(this);
        elemProps.setOrientation(LinearLayout.HORIZONTAL);
        elemProps.setGravity(Gravity.CENTER_VERTICAL);

        final String[] fontNames = {"Sans", "Bold", "Курсив", "Serif"};
        final int[] curFont = {0};
        elemFontBtn = makeBtn("Шрифт: Sans", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams efLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        efLp.rightMargin = dp(6);
        elemFontBtn.setLayoutParams(efLp);
        elemFontBtn.setOnClickListener(v -> {
            curFont[0] = (curFont[0] + 1) % fontNames.length;
            elemFontBtn.setText(tr("Шрифт: ", "Font: ") + fontNames[curFont[0]]);
            annotateView.updateSelectedFont(curFont[0]);
        });
        elemProps.addView(elemFontBtn);

        Button eSm = makeBtn("A−", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams esmLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        esmLp.rightMargin = dp(6);
        eSm.setLayoutParams(esmLp);
        eSm.setOnClickListener(v -> annotateView.changeSelectedSize(-4f));
        elemProps.addView(eSm);

        Button eLg = makeBtn("A+", Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams elgLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elgLp.rightMargin = dp(6);
        eLg.setLayoutParams(elgLp);
        eLg.setOnClickListener(v -> annotateView.changeSelectedSize(4f));
        elemProps.addView(eLg);

        Button eOk = makeBtn(tr("Применить", "Apply"), Color.WHITE, Color.parseColor("#0E0F12"));
        eOk.setOnClickListener(v -> {
            hideKeyboard();
            annotateView.deselectElement();
        });
        elemProps.addView(eOk);

        elemPropScroll.addView(elemProps);
        elementBar.addView(elemPropScroll);
        elementBar.setVisibility(View.GONE);
        canvasEditTopPill.addView(elementBar);

        annotateView.setElementListener((item, reqKb) -> {
            if (item == null) {
                elementBar.setVisibility(View.GONE);
                hideKeyboard();
                return;
            }
            elementBar.setVisibility(View.VISIBLE);
            boolean isText = (item.type == AnnotateView.TOOL_TEXT);
            inlineEdit.setVisibility(isText ? View.VISIBLE : View.GONE);
            elemFontBtn.setVisibility(isText ? View.VISIBLE : View.GONE);
            if (isText) {
                curFont[0] = item.fontIdx;
                elemFontBtn.setText(tr("Шрифт: ", "Font: ") + fontNames[item.fontIdx % fontNames.length]);
                updatingInlineEdit = true;
                inlineEdit.setText(item.text);
                inlineEdit.setSelection(inlineEdit.getText().length());
                updatingInlineEdit = false;
                if (reqKb) {
                    inlineEdit.requestFocus();
                    android.view.inputmethod.InputMethodManager imm =
                            (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                    if (imm != null) imm.showSoftInput(inlineEdit, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT);
                }
            } else {
                hideKeyboard();
            }
        });

        canvasEditTopPill.setVisibility(View.GONE);
        canvasView.addView(canvasEditTopPill, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Bottom tools dock (Full-width edge-to-edge solid dark bar — never overflows!)
        canvasBotDock = new HorizontalScrollView(this);
        canvasBotDock.setHorizontalScrollBarEnabled(false);
        canvasBotDock.setBackgroundColor(Color.argb(244, 20, 22, 28));
        canvasBotDock.setElevation(dp(10));

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(10), dp(10), dp(10), dp(12));

        Object[][] toolDefs = {
                {AnnotateView.TOOL_PAN, tr("✥ Рука", "✥ Pan")},
                {AnnotateView.TOOL_PEN, tr("✎ Перо", "✎ Pen")},
                {AnnotateView.TOOL_PENCIL, tr("╱ Карандаш", "╱ Pencil")},
                {AnnotateView.TOOL_HIGHLIGHT, tr("▬ Маркер", "▬ Marker")},
                {AnnotateView.TOOL_TEXT, tr("T Текст", "T Text")},
                {AnnotateView.TOOL_CHECK, "✓"},
                {AnnotateView.TOOL_CROSS, "✕"},
                {AnnotateView.TOOL_CIRCLE, "○"},
                {AnnotateView.TOOL_LINE, tr("━ Линия", "━ Line")},
                {AnnotateView.TOOL_RECT, tr("□ Рамка", "□ Box")},
                {AnnotateView.TOOL_ERASER, tr("⌫ Ластик", "⌫ Erase")}
        };
        for (Object[] td : toolDefs) {
            int tId = (Integer) td[0];
            Button tb = makeBtn((String) td[1], Color.parseColor("#22252C"), Color.WHITE);
            tb.setTag(tId);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            tb.setLayoutParams(lp);
            tb.setOnClickListener(v -> selectTool(tId));
            toolButtons.add(tb);
            tools.addView(tb);
        }

        Button szBtn = makeBtn(tr("Размер: XS", "Size: XS"), Color.parseColor("#22252C"), Color.WHITE);
        LinearLayout.LayoutParams szLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        szLp.rightMargin = dp(8);
        szBtn.setLayoutParams(szLp);
        szBtn.setOnClickListener(v -> {
            sizeIdx = (sizeIdx + 1) % SIZES.length;
            annotateView.setStrokeWidth(SIZES[sizeIdx]);
            szBtn.setText(tr("Размер: ", "Size: ") + SIZE_LABELS[sizeIdx]);
        });
        tools.addView(szBtn);

        int[] palette = {
                Color.parseColor("#3B82F6"), Color.parseColor("#111827"),
                Color.parseColor("#EF4444"), Color.parseColor("#22C55E"),
                Color.parseColor("#A855F7"), Color.parseColor("#FACC15"),
                Color.WHITE
        };
        for (int col : palette) {
            View sw = new View(this);
            sw.setBackground(pillBg(col, 14, Color.argb(140, 255, 255, 255)));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(26), dp(26));
            slp.rightMargin = dp(6);
            sw.setLayoutParams(slp);
            sw.setOnClickListener(v -> annotateView.setColor(col));
            tools.addView(sw);
        }

        Button clrBtn = makeBtn(tr("✕ Очистить", "✕ Clear"), Color.parseColor("#22252C"), Color.parseColor("#D1D5DB"));
        clrBtn.setOnClickListener(v -> annotateView.clearOverlay());
        tools.addView(clrBtn);

        canvasBotDock.addView(tools);
        canvasBotDock.setVisibility(View.GONE);
        canvasView.addView(canvasBotDock, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));

        // Full-screen touch-blocking loading overlay (prevents swiping while PDF/Images load into RAM)
        canvasLoadingOverlay = new LinearLayout(this);
        canvasLoadingOverlay.setOrientation(LinearLayout.VERTICAL);
        canvasLoadingOverlay.setGravity(Gravity.CENTER);
        canvasLoadingOverlay.setBackgroundColor(Color.argb(215, 14, 16, 22));
        canvasLoadingOverlay.setClickable(true);
        canvasLoadingOverlay.setFocusable(true);
        canvasLoadingOverlay.setElevation(dp(18));

        LinearLayout loadCard = new LinearLayout(this);
        loadCard.setOrientation(LinearLayout.VERTICAL);
        loadCard.setGravity(Gravity.CENTER_HORIZONTAL);
        loadCard.setBackground(pillBg(Color.parseColor("#1C1E26"), 18, Color.argb(35, 255, 255, 255)));
        loadCard.setPadding(dp(28), dp(22), dp(28), dp(22));

        canvasLoadingTxt = new TextView(this);
        canvasLoadingTxt.setText(tr("Загрузка…", "Loading…"));
        canvasLoadingTxt.setTextColor(Color.WHITE);
        canvasLoadingTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        canvasLoadingTxt.setTypeface(Typeface.DEFAULT_BOLD);
        canvasLoadingTxt.setGravity(Gravity.CENTER);
        loadCard.addView(canvasLoadingTxt);

        canvasLoadingBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        canvasLoadingBar.setIndeterminate(false);
        canvasLoadingBar.setMax(100);
        canvasLoadingBar.setProgress(0);
        canvasLoadingBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        canvasLoadingBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.argb(60, 255, 255, 255)));
        LinearLayout.LayoutParams pbLp = new LinearLayout.LayoutParams(dp(220), dp(8));
        pbLp.topMargin = dp(14);
        loadCard.addView(canvasLoadingBar, pbLp);

        canvasLoadingOverlay.addView(loadCard, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        canvasLoadingOverlay.setVisibility(View.GONE);
        canvasView.addView(canvasLoadingOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        selectTool(AnnotateView.TOOL_PEN);
    }

    private void showCanvasLoading(int cur, int total) {
        showCanvasLoading(tr("Загрузка… ", "Loading… "), cur, total);
    }

    private void showCanvasLoading(String prefix, int cur, int total) {
        runOnUiThread(() -> {
            if (canvasLoadingOverlay == null) return;
            canvasLoadingOverlay.setVisibility(View.VISIBLE);
            canvasLoadingTxt.setText(prefix + cur + " / " + Math.max(1, total));
            canvasLoadingBar.setMax(Math.max(1, total));
            canvasLoadingBar.setProgress(Math.min(cur, Math.max(1, total)));
        });
    }

    private void hideCanvasLoading() {
        runOnUiThread(() -> {
            if (canvasLoadingOverlay != null) canvasLoadingOverlay.setVisibility(View.GONE);
        });
    }

    private void setCanvasEditMode(boolean edit) {
        annotateView.setEditMode(edit);
        if (edit) {
            canvasHudVisible = false;
            if (canvasEditTitleTxt != null && currentName != null) canvasEditTitleTxt.setText(currentName);
        }
        updateCanvasBars();
    }

    private void updateCanvasBars() {
        boolean edit = annotateView.isEditMode();
        canvasEditTopPill.setVisibility(edit ? View.VISIBLE : View.GONE);
        canvasBotDock.setVisibility(edit ? View.VISIBLE : View.GONE);
        boolean showTop = !edit && canvasHudVisible;
        if (edit) {
            applyBarBlur(canvasEditTopPill, annotateView, true);
            applyBarBlur(canvasBotDock, annotateView, false);
        }
        if (showTop) {
            applyBarBlur(canvasTopPill, annotateView, true);
            applyBarBlur(canvasReadBotPill, annotateView, false);
        }
        animateHudBar(canvasTopPill, showTop, true);
        animateHudBar(canvasReadBotPill, showTop, false);
    }

    private void animateHudBar(View bar, boolean show, boolean fromTop) {
        if (bar == null) return;
        float offY = fromTop ? -dp(96) : dp(96);
        bar.animate().cancel();
        if (show) {
            if (bar.getVisibility() != View.VISIBLE) {
                bar.setVisibility(View.VISIBLE);
                bar.setTranslationY(offY);
                bar.setAlpha(0f);
            }
            bar.animate()
                    .translationY(0f)
                    .alpha(1f)
                    .setDuration(220)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .withEndAction(null)
                    .start();
        } else {
            if (bar.getVisibility() == View.VISIBLE) {
                bar.animate()
                        .translationY(offY)
                        .alpha(0f)
                        .setDuration(180)
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .withEndAction(() -> bar.setVisibility(View.GONE))
                        .start();
            }
        }
    }

    private void selectTool(int tId) {
        annotateView.setTool(tId);
        for (Button b : toolButtons) {
            boolean on = ((Integer) b.getTag()) == tId;
            b.setBackground(pillBg(on ? Color.WHITE : Color.parseColor("#22252C"), 12, Color.argb(38, 255, 255, 255)));
            b.setTextColor(on ? Color.parseColor("#0E0F12") : Color.WHITE);
        }
    }

    private void applyFullscreen(boolean on) {
        View decor = getWindow().getDecorView();
        if (on) {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        } else {
            decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    private void showScreen(int idx) {
        int prev = currentScreen;
        currentScreen = idx;
        applyImmersiveFullscreen();
        if (idx == 0 || idx == 1) {
            bookTopBar.setVisibility(View.GONE);
            bookBotBar.setVisibility(View.GONE);
        }
        if (idx == 2) {
            canvasHudVisible = false;
            setCanvasEditMode(false);
        }

        float px = (lastBookPivotX >= 0f) ? lastBookPivotX : (root.getWidth() * 0.5f);
        float py = (lastBookPivotY >= 0f) ? lastBookPivotY : (root.getHeight() * 0.5f);

        if (prev == 0 && (idx == 1 || idx == 2)) {
            libraryView.setVisibility(View.GONE);
            bookView.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
            canvasView.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
            View target = (idx == 1) ? bookView : canvasView;
            target.animate().cancel();
            target.setPivotX(px);
            target.setPivotY(py);
            target.setScaleX(0.24f);
            target.setScaleY(0.24f);
            target.setAlpha(0f);
            target.animate()
                    .scaleX(1f)
                    .scaleY(1f)
                    .alpha(1f)
                    .setDuration(280)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.7f))
                    .withEndAction(null)
                    .start();
        } else if ((prev == 1 || prev == 2) && idx == 0) {
            libraryView.setVisibility(View.VISIBLE);
            final View leaving = (prev == 1) ? bookView : canvasView;
            if (prev == 1) canvasView.setVisibility(View.GONE);
            else bookView.setVisibility(View.GONE);
            leaving.setVisibility(View.VISIBLE);
            leaving.animate().cancel();
            leaving.setPivotX(px);
            leaving.setPivotY(py);
            leaving.setScaleX(1f);
            leaving.setScaleY(1f);
            leaving.setAlpha(1f);
            leaving.animate()
                    .scaleX(0.24f)
                    .scaleY(0.24f)
                    .alpha(0f)
                    .setDuration(240)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                    .withEndAction(() -> {
                        leaving.setVisibility(View.GONE);
                        leaving.setScaleX(1f);
                        leaving.setScaleY(1f);
                        leaving.setAlpha(1f);
                    })
                    .start();
        } else {
            libraryView.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
            bookView.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
            canvasView.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        }
    }

    // --- File & Library Ops ---
    private File libDir() { File d = new File(getFilesDir(), "library"); if (!d.exists()) d.mkdirs(); return d; }
    private File overlayDir() { File d = new File(getFilesDir(), "overlays"); if (!d.exists()) d.mkdirs(); return d; }

    private static boolean isSupportedFile(String name) {
        if (name == null) return false;
        String l = name.toLowerCase();
        return l.endsWith(".epub") || l.endsWith(".fb2") || l.endsWith(".fb2.zip") || l.endsWith(".txt")
                || l.endsWith(".pdf") || l.endsWith(".zip") || l.endsWith(".cbz")
                || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png") || l.endsWith(".webp") || l.endsWith(".bmp");
    }

    private static String fileKind(String name) {
        String l = name.toLowerCase();
        if (l.endsWith(".pdf")) return "pdf";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png") || l.endsWith(".webp") || l.endsWith(".bmp")) return "image";
        return "book";
    }

    private List<String> getCustomCategories() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("custom_categories", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String s = arr.optString(i, "").trim();
                if (!s.isEmpty()) out.add(s);
            }
        } catch (Exception ignored) {}
        return out;
    }

    private void saveCustomCategories(List<String> cats) {
        JSONArray arr = new JSONArray();
        for (String c : cats) arr.put(c);
        prefs.edit().putString("custom_categories", arr.toString()).apply();
    }

    private void rebuildFilterPills() {
        if (libFiltersRow == null) return;
        libFiltersRow.removeAllViews();
        int fActBg = appBeige ? Color.parseColor("#A68665") : Color.WHITE;
        int fActTxt = appBeige ? Color.parseColor("#FFFDF8") : Color.parseColor("#111216");
        int fInactBg = appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#1E2028");
        int fInactTxt = appBeige ? Color.parseColor("#5C4D3C") : Color.parseColor("#D1D5DB");

        if (libFilterIndicator != null) {
            libFilterIndicator.setBackground(pillBg(fActBg, 20, 0));
        }

        List<String[]> defs = new ArrayList<>();
        defs.add(new String[]{"all", tr("Все", "All")});
        defs.add(new String[]{"book", tr("Книги", "Books")});
        defs.add(new String[]{"pdf", "PDF"});
        defs.add(new String[]{"image", tr("Фото", "Photos")});
        for (String cat : getCustomCategories()) {
            defs.add(new String[]{"cat:" + cat, cat});
        }

        List<Button> allPills = new ArrayList<>();
        final Button[] activePillRef = {null};
        for (String[] fd : defs) {
            final String key = fd[0];
            final String label = fd[1];
            boolean active = key.equals(libFilter);
            Button fb = makeBtn(label, Color.TRANSPARENT, active ? fActTxt : fInactTxt);
            fb.setBackground(active ? null : pillBg(fInactBg, 20, 0));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            fb.setLayoutParams(lp);
            if (active) activePillRef[0] = fb;
            fb.setOnClickListener(v -> {
                if (key.equals(libFilter)) return;
                libFilter = key;
                for (Button x : allPills) {
                    boolean isAct = (x == fb);
                    x.setBackground(isAct ? null : pillBg(fInactBg, 20, 0));
                    x.setTextColor(isAct ? fActTxt : fInactTxt);
                }
                animateFilterIndicatorTo(fb, true);
                refreshLibrary();
                if (libGrid != null) {
                    libGrid.setAlpha(0.35f);
                    libGrid.animate().alpha(1f).setDuration(180).start();
                }
            });
            if (key.startsWith("cat:")) {
                fb.setOnLongClickListener(v -> {
                    String catName = key.substring(4);
                    AppleSheet sheet = new AppleSheet(root, catName);
                    sheet.addActionRow(tr("Удалить категорию", "Delete Category"), Color.parseColor("#FF453A"), () -> {
                        List<String> cats = getCustomCategories();
                        cats.remove(catName);
                        saveCustomCategories(cats);
                        if (key.equals(libFilter)) libFilter = "all";
                        rebuildFilterPills();
                        refreshLibrary();
                        sheet.dismiss();
                    });
                    sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#8E8E93"), sheet::dismiss);
                    sheet.show();
                    return true;
                });
            }
            allPills.add(fb);
            libFiltersRow.addView(fb);
        }

        // '+' pill at the end to create a new custom category
        Button addCatBtn = makeBtn("+", fInactBg, fInactTxt);
        addCatBtn.setBackground(pillBg(fInactBg, 20, appBeige ? Color.argb(40, 43, 35, 24) : Color.argb(35, 255, 255, 255)));
        addCatBtn.setOnClickListener(v -> showAddCategorySheet(null));
        libFiltersRow.addView(addCatBtn);

        if (activePillRef[0] != null) {
            final Button target = activePillRef[0];
            target.post(() -> animateFilterIndicatorTo(target, false));
        }
    }

    private void animateFilterIndicatorTo(View target, boolean animate) {
        if (libFilterIndicator == null || target == null) return;
        int targetW = target.getWidth();
        int targetH = target.getHeight();
        float targetX = target.getLeft();
        if (targetW <= 0 || targetH <= 0) return;

        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) libFilterIndicator.getLayoutParams();
        if (!animate || lp.width <= 0) {
            lp.width = targetW;
            lp.height = targetH;
            libFilterIndicator.setLayoutParams(lp);
            libFilterIndicator.setTranslationX(targetX);
            return;
        }
        int startW = lp.width;
        android.animation.ValueAnimator wa = android.animation.ValueAnimator.ofInt(startW, targetW);
        wa.setDuration(220);
        wa.setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f));
        wa.addUpdateListener(a -> {
            FrameLayout.LayoutParams cur = (FrameLayout.LayoutParams) libFilterIndicator.getLayoutParams();
            cur.width = (Integer) a.getAnimatedValue();
            cur.height = targetH;
            libFilterIndicator.setLayoutParams(cur);
        });
        wa.start();
        libFilterIndicator.animate()
                .translationX(targetX)
                .setDuration(220)
                .setInterpolator(new android.view.animation.DecelerateInterpolator(1.5f))
                .start();
    }

    private void showAddCategorySheet(DocItem assignToItem) {
        AppleSheet sheet = new AppleSheet(root, tr("Новая категория", "New Category"));
        android.widget.EditText et = new android.widget.EditText(this);
        et.setHint(tr("Название категории...", "Category name..."));
        et.setHintTextColor(appBeige ? Color.parseColor("#8A7A66") : Color.parseColor("#8E8E93"));
        et.setTextColor(appBeige ? Color.parseColor("#2B2318") : Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        et.setSingleLine(true);
        et.setBackground(pillBg(
                appBeige ? Color.parseColor("#E7DAC5") : Color.parseColor("#232632"),
                12,
                appBeige ? Color.argb(40, 43, 35, 24) : Color.argb(35, 255, 255, 255)));
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.bottomMargin = dp(12);
        sheet.getContent().addView(et, elp);

        sheet.addActionRow(tr("✓ Создать", "✓ Create"), Color.WHITE, () -> {
            String name = et.getText().toString().trim();
            if (name.isEmpty()) return;
            List<String> cats = getCustomCategories();
            if (!cats.contains(name)) {
                cats.add(name);
                saveCustomCategories(cats);
            }
            if (assignToItem != null) {
                int sep = assignToItem.fileName.indexOf("__");
                String docId = sep >= 0 ? assignToItem.fileName.substring(0, sep) : md5Short(assignToItem.fileName);
                prefs.edit().putString("cat_" + docId, name).apply();
            }
            hideKeyboard();
            sheet.dismiss();
            rebuildFilterPills();
            refreshLibrary();
        });
        sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#8E8E93"), () -> {
            hideKeyboard();
            sheet.dismiss();
        });
        sheet.show();
    }

    private void showMoveToCategorySheet(DocItem item) {
        int sep = item.fileName.indexOf("__");
        String docId = sep >= 0 ? item.fileName.substring(0, sep) : md5Short(item.fileName);
        String curCat = prefs.getString("cat_" + docId, "");
        List<String> cats = getCustomCategories();

        AppleSheet sheet = new AppleSheet(root, tr("Переместить в категорию", "Move to Category"));
        for (String cat : cats) {
            boolean active = cat.equals(curCat);
            sheet.addActionRow((active ? "✓  " : "    ") + cat,
                    active ? Color.parseColor("#0A84FF") : Color.WHITE, () -> {
                        prefs.edit().putString("cat_" + docId, cat).apply();
                        sheet.dismiss();
                        refreshLibrary();
                    });
        }
        if (!curCat.isEmpty()) {
            sheet.addActionRow(tr("Убрать из категории", "Remove from Category"), Color.parseColor("#FF453A"), () -> {
                prefs.edit().remove("cat_" + docId).apply();
                sheet.dismiss();
                refreshLibrary();
            });
        }
        sheet.addActionRow(tr("+ Новая категория", "+ New Category"), Color.WHITE, () -> {
            sheet.dismiss();
            showAddCategorySheet(item);
        });
        sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#8E8E93"), sheet::dismiss);
        sheet.show();
    }

    private void refreshLibrary() {
        visibleDocs.clear();
        File[] files = libDir().listFiles();
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            for (File f : files) {
                if (!f.isFile()) continue;
                String fn = f.getName();
                int sep = fn.indexOf("__");
                String docId = sep >= 0 ? fn.substring(0, sep) : md5Short(fn);
                String rawName = sep >= 0 ? fn.substring(sep + 2) : fn;
                if (!isSupportedFile(rawName)) continue;
                String kind = fileKind(rawName);
                if (libFilter.startsWith("cat:")) {
                    String wantCat = libFilter.substring(4);
                    String bookCat = prefs.getString("cat_" + docId, "");
                    if (!wantCat.equals(bookCat)) continue;
                } else if (!"all".equals(libFilter) && !libFilter.equals(kind)) {
                    continue;
                }
                String customTitle = prefs.getString("title_" + docId, null);
                DocItem item = new DocItem();
                item.fileName = fn;
                item.name = (customTitle != null && !customTitle.isEmpty()) ? customTitle : rawName;
                item.kind = kind;
                item.sizeKb = Math.max(1, f.length() / 1024);
                visibleDocs.add(item);
            }
        }
        libAdapter.notifyDataSetChanged();
        emptyView.setVisibility(visibleDocs.isEmpty() ? View.VISIBLE : View.GONE);
        libGrid.setVisibility(visibleDocs.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void openDocItem(DocItem item) {
        File f = new File(libDir(), item.fileName);
        if (!f.exists()) return;
        f.setLastModified(System.currentTimeMillis());
        bookCoverIntro = false;
        int sep = item.fileName.indexOf("__");
        currentFile = f;
        currentDocId = sep >= 0 ? item.fileName.substring(0, sep) : md5Short(item.fileName);
        currentName = item.name;
        currentKind = item.kind;

        if ("book".equals(item.kind)) {
            new Thread(() -> {
                try {
                    JSONObject book = BookParser.parseBook(f, item.fileName);
                    Bitmap coverBmp = null;
                    try {
                        byte[] cb = BookParser.extractCoverBytes(f, f.getName());
                        if (cb != null && cb.length > 100) coverBmp = BitmapFactory.decodeByteArray(cb, 0, cb.length);
                    } catch (Throwable ignored) {}
                    final Bitmap fCover = coverBmp;
                    runOnUiThread(() -> {
                        currentChapters = book.optJSONArray("chapters");
                        bookTitleTxt.setText(item.name);
                        currentChapterIdx = prefs.getInt("ch_" + currentDocId, 0);
                        int savedPage = prefs.getInt("pg_" + currentDocId, 0);
                        if (currentChapters == null || currentChapterIdx >= currentChapters.length()) {
                            currentChapterIdx = 0; savedPage = 0;
                        }
                        final int token = ++openToken;
                        final int fPage = savedPage;
                        JSONObject curCh = currentChapters != null ? currentChapters.optJSONObject(currentChapterIdx) : null;
                        boolean atCover = curCh != null && curCh.optBoolean("isCover", false);
                        boolean atStart = currentChapterIdx == 0 && savedPage == 0;
                        if (!atCover && !atStart) {
                            // Imitate the title page first, then jump to the saved reading position
                            bookCoverIntro = true;
                            bookPageView.setCoverPage(fCover, item.name);
                            showScreen(1);
                            root.postDelayed(() -> {
                                if (token != openToken) return;
                                bookCoverIntro = false;
                                if (bookView.getVisibility() != View.VISIBLE) return;
                                loadCurrentChapter(fPage);
                            }, 650);
                        } else {
                            if (!atCover) bookPageView.setCoverPage(fCover, item.name);
                            showScreen(1);
                            loadCurrentChapter(savedPage);
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Ошибка: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        } else if ("pdf".equals(item.kind)) {
            try {
                closePdf();
                pdfPfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                pdfRenderer = new PdfRenderer(pdfPfd);
                final int targetPage = Math.max(0, Math.min(pdfRenderer.getPageCount() - 1, prefs.getInt("pdf_" + currentDocId, 0)));
                canvasTitleTxt.setText(item.name);
                final int token = ++openToken;
                // Show the title page synchronously so the previous document never flashes
                Bitmap cover = null;
                synchronized (pdfLock) {
                    try { cover = renderPdfPageLocked(0, 1150); } catch (Exception ignored) {}
                }
                pdfPageIdx = 0;
                if (cover != null) {
                    putPdfCache(0, cover, targetPage);
                    File ov0 = new File(overlayDir(), currentDocId + "_p0.png");
                    annotateView.setPageBitmaps(cover, ov0.exists() ? BitmapFactory.decodeFile(ov0.getAbsolutePath()) : null);
                } else {
                    annotateView.setPageBitmaps(null, null);
                }
                pdfPageLbl.setText((targetPage + 1) + " / " + pdfRenderer.getPageCount());
                showScreen(2);
                if (targetPage == 0) {
                    renderCurrentPdfPage();
                } else {
                    root.postDelayed(() -> {
                        if (token != openToken || pdfRenderer == null || !"pdf".equals(currentKind)) return;
                        if (pdfPageIdx != 0) return; // user already navigated
                        pdfPageIdx = targetPage;
                        renderCurrentPdfPage();
                    }, 650);
                }
            } catch (Exception e) {
                Toast.makeText(this, "Ошибка PDF: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else {
            collectImageDocs(item.fileName);
            ++openToken;
            Bitmap first = buildImagePage(imageIdx);
            if (first != null) {
                putImageCache(imageIdx, first, imageIdx);
                annotateView.setPageBitmaps(first, null);
            } else {
                annotateView.setPageBitmaps(null, null);
            }
            showScreen(2);
            renderCurrentImage();
        }
    }

    private void collectImageDocs(String activeFileName) {
        synchronized (imgPreviewCache) {
            imgPreviewCache.clear();
            imgCacheBytes = 0L;
        }
        imageDocs.clear();
        imageIdx = 0;
        File[] files = libDir().listFiles();
        if (files != null) {
            Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
            for (File f : files) {
                if (!f.isFile()) continue;
                String fn = f.getName();
                int sep = fn.indexOf("__");
                String display = sep >= 0 ? fn.substring(sep + 2) : fn;
                if (!"image".equals(fileKind(display))) continue;
                DocItem di = new DocItem();
                di.fileName = fn;
                di.name = display;
                di.kind = "image";
                if (fn.equals(activeFileName)) imageIdx = imageDocs.size();
                imageDocs.add(di);
            }
        }
    }

    private Bitmap decodeSampledBitmap(File f, int maxDim) {
        return decodeSampledBitmap(f, maxDim, Bitmap.Config.ARGB_8888);
    }

    private Bitmap decodeSampledBitmap(File f, int maxDim, Bitmap.Config cfg) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        int sample = 1;
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2;
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = sample;
        opts.inPreferredConfig = cfg;
        return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
    }

    private static final long CACHE_RAM_BUDGET_BYTES = 200L * 1024L * 1024L; // 200 MB RAM cap
    private final Map<Integer, Bitmap> imgPreviewCache = new HashMap<>();
    private long imgCacheBytes = 0L;
    private volatile int imgRenderSeq = 0;

    private Bitmap buildImagePage(int idx) {
        if (idx < 0 || idx >= imageDocs.size()) return null;
        DocItem di = imageDocs.get(idx);
        File f = new File(libDir(), di.fileName);
        if (!f.exists()) return null;
        return decodeSampledBitmap(f, 1280, Bitmap.Config.ARGB_8888);
    }

    private void putImageCache(int idx, Bitmap bmp, int centerIdx) {
        synchronized (imgPreviewCache) {
            Bitmap prev = imgPreviewCache.put(idx, bmp);
            if (prev != null) imgCacheBytes -= prev.getAllocationByteCount();
            imgCacheBytes += bmp.getAllocationByteCount();
            // Evict furthest pages ONLY if RAM budget (120 MB) is exceeded
            while (imgCacheBytes > CACHE_RAM_BUDGET_BYTES && imgPreviewCache.size() > 5) {
                int worstKey = -1, worstDist = -1;
                for (Integer k : imgPreviewCache.keySet()) {
                    int d = Math.abs(k - centerIdx);
                    if (d > worstDist) { worstDist = d; worstKey = k; }
                }
                if (worstKey < 0) break;
                Bitmap rem = imgPreviewCache.remove(worstKey);
                if (rem != null) imgCacheBytes -= rem.getAllocationByteCount();
            }
        }
    }

    private void prefetchImageNeighbors(int centerIdx, int seq) {
        pdfExec.execute(() -> {
            int total = imageDocs.size();
            for (int dist = 1; dist < total; dist++) {
                if (seq != imgRenderSeq) return;
                int[] candidates = {centerIdx + dist, centerIdx - dist};
                for (int idx : candidates) {
                    if (seq != imgRenderSeq) return;
                    if (idx < 0 || idx >= total) continue;
                    synchronized (imgPreviewCache) {
                        if (imgPreviewCache.containsKey(idx)) continue;
                        if (imgCacheBytes >= CACHE_RAM_BUDGET_BYTES && dist > 3) return;
                    }
                    Bitmap bmp = buildImagePage(idx);
                    if (bmp != null && seq == imgRenderSeq) {
                        putImageCache(idx, bmp, centerIdx);
                    }
                }
            }
        });
    }

    private void renderCurrentImage() {
        if (imageDocs.isEmpty() || imageIdx < 0 || imageIdx >= imageDocs.size()) return;
        final int targetIdx = imageIdx;
        final int seq = ++imgRenderSeq;
        DocItem item = imageDocs.get(targetIdx);
        File f = new File(libDir(), item.fileName);
        int sep = item.fileName.indexOf("__");
        final String docId = sep >= 0 ? item.fileName.substring(0, sep) : md5Short(item.fileName);
        currentFile = f;
        currentDocId = docId;
        currentName = item.name;
        currentKind = "image";
        canvasTitleTxt.setText(item.name);
        pdfPageLbl.setText("1 / 1");
        annotateView.setBookmarked(isPageBookmarked(0, 0));

        Bitmap cached;
        synchronized (imgPreviewCache) {
            cached = imgPreviewCache.get(targetIdx);
        }
        if (cached != null && !cached.isRecycled()) {
            File ovFile = new File(overlayDir(), docId + "_img.png");
            Bitmap ov = ovFile.exists() ? BitmapFactory.decodeFile(ovFile.getAbsolutePath()) : null;
            annotateView.setPageBitmaps(cached, ov);
            prefetchImageNeighbors(targetIdx, seq);
            return;
        }

        showCanvasLoading(0, Math.min(imageDocs.size(), 15));
        pdfExec.execute(() -> {
            if (seq != imgRenderSeq) return;
            int total = imageDocs.size();
            int batchTarget = Math.min(total, 15);
            Bitmap curBmp = buildImagePage(targetIdx);
            if (curBmp == null || seq != imgRenderSeq) { hideCanvasLoading(); return; }
            putImageCache(targetIdx, curBmp, targetIdx);
            File ovFile = new File(overlayDir(), docId + "_img.png");
            Bitmap ov = ovFile.exists() ? BitmapFactory.decodeFile(ovFile.getAbsolutePath()) : null;
            runOnUiThread(() -> {
                if (seq != imgRenderSeq) return;
                annotateView.setPageBitmaps(curBmp, ov);
            });
            int loaded = 1;
            showCanvasLoading(loaded, batchTarget);
            for (int dist = 1; dist < total && loaded < batchTarget; dist++) {
                if (seq != imgRenderSeq) return;
                int[] candidates = {targetIdx + dist, targetIdx - dist};
                for (int idx : candidates) {
                    if (seq != imgRenderSeq || loaded >= batchTarget) break;
                    if (idx < 0 || idx >= total) continue;
                    synchronized (imgPreviewCache) {
                        if (imgPreviewCache.containsKey(idx)) continue;
                        if (imgCacheBytes >= CACHE_RAM_BUDGET_BYTES) break;
                    }
                    Bitmap b = buildImagePage(idx);
                    if (b != null && seq == imgRenderSeq) {
                        putImageCache(idx, b, targetIdx);
                        loaded++;
                        showCanvasLoading(loaded, batchTarget);
                    }
                }
            }
            hideCanvasLoading();
            prefetchImageNeighbors(targetIdx, seq);
        });
    }

    private final Object pdfLock = new Object();       // ONLY for PdfRenderer (background thread ONLY!)
    private final Object pdfCacheLock = new Object();  // Fast <0.01ms Map lookup (safe on UI thread!)
    private final Map<Integer, Bitmap> pdfPreviewCache = new HashMap<>();
    private long pdfCacheBytes = 0L;
    private final java.util.concurrent.ExecutorService pdfExec = java.util.concurrent.Executors.newSingleThreadExecutor();
    private volatile int pdfRenderSeq = 0;

    private Bitmap renderPdfPageLocked(int targetIdx, int maxW) {
        if (pdfRenderer == null || targetIdx < 0 || targetIdx >= pdfRenderer.getPageCount()) return null;
        PdfRenderer.Page page = pdfRenderer.openPage(targetIdx);
        try {
            float scale = Math.min(2.0f, (float) maxW / Math.max(1, page.getWidth()));
            int w = Math.max(1, Math.round(page.getWidth() * scale));
            int h = Math.max(1, Math.round(page.getHeight() * scale));
            Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            bmp.eraseColor(Color.WHITE);
            page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bmp;
        } finally {
            page.close();
        }
    }

    private void putPdfCache(int idx, Bitmap bmp, int centerIdx) {
        synchronized (pdfCacheLock) {
            Bitmap prev = pdfPreviewCache.put(idx, bmp);
            if (prev != null) pdfCacheBytes -= prev.getAllocationByteCount();
            pdfCacheBytes += bmp.getAllocationByteCount();
            // Evict furthest pages ONLY if 120 MB RAM budget is exceeded
            while (pdfCacheBytes > CACHE_RAM_BUDGET_BYTES && pdfPreviewCache.size() > 5) {
                int worstKey = -1, worstDist = -1;
                for (Integer k : pdfPreviewCache.keySet()) {
                    int d = Math.abs(k - centerIdx);
                    if (d > worstDist) { worstDist = d; worstKey = k; }
                }
                if (worstKey < 0) break;
                Bitmap rem = pdfPreviewCache.remove(worstKey);
                if (rem != null) pdfCacheBytes -= rem.getAllocationByteCount();
            }
        }
    }

    private void prefetchPdfNeighbors(int centerIdx, int seq) {
        pdfExec.execute(() -> {
            int total;
            synchronized (pdfLock) {
                if (pdfRenderer == null) return;
                total = pdfRenderer.getPageCount();
            }
            // Stream outward from current page until whole PDF or 120 MB RAM cap is filled!
            for (int dist = 1; dist < total; dist++) {
                if (seq != pdfRenderSeq) return;
                int[] candidates = {centerIdx + dist, centerIdx - dist};
                for (int idx : candidates) {
                    if (seq != pdfRenderSeq) return;
                    if (idx < 0 || idx >= total) continue;
                    synchronized (pdfCacheLock) {
                        if (pdfPreviewCache.containsKey(idx)) continue;
                        if (pdfCacheBytes >= CACHE_RAM_BUDGET_BYTES && dist > 3) return;
                    }
                    Bitmap bmp = null;
                    synchronized (pdfLock) {
                        if (pdfRenderer == null || idx < 0 || idx >= pdfRenderer.getPageCount()) continue;
                        try {
                            bmp = renderPdfPageLocked(idx, 1150);
                        } catch (Exception ignored) {}
                    }
                    if (bmp != null && seq == pdfRenderSeq) {
                        putPdfCache(idx, bmp, centerIdx);
                    }
                }
            }
        });
    }

    private Bitmap renderAdjacentComposite(int dir) {
        // NEVER blocks UI thread on pdfLock or disk decode — instant 0ms RAM cache lookup!
        try {
            if ("pdf".equals(currentKind) && pdfRenderer != null) {
                int target = pdfPageIdx + dir;
                if (target < 0 || target >= pdfRenderer.getPageCount()) return null;
                synchronized (pdfCacheLock) {
                    Bitmap cached = pdfPreviewCache.get(target);
                    if (cached != null && !cached.isRecycled()) return cached;
                }
                return null;
            } else if ("image".equals(currentKind) && !imageDocs.isEmpty()) {
                int target = imageIdx + dir;
                if (target < 0 || target >= imageDocs.size()) return null;
                synchronized (imgPreviewCache) {
                    Bitmap cached = imgPreviewCache.get(target);
                    if (cached != null && !cached.isRecycled()) return cached;
                }
                return null;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void renderCurrentPdfPage() {
        if (pdfRenderer == null) return;
        final int targetIdx = pdfPageIdx;
        final String docId = currentDocId;
        final int seq = ++pdfRenderSeq;
        prefs.edit().putInt("pdf_" + docId, targetIdx).apply();
        pdfPageLbl.setText((targetIdx + 1) + " / " + pdfRenderer.getPageCount());
        annotateView.setBookmarked(isPageBookmarked(0, targetIdx));

        // 1. If already in RAM cache -> show immediately (0ms, zero stutter!)
        Bitmap cached;
        synchronized (pdfCacheLock) {
            cached = pdfPreviewCache.get(targetIdx);
        }
        if (cached != null && !cached.isRecycled()) {
            File ovFile = new File(overlayDir(), docId + "_p" + targetIdx + ".png");
            Bitmap ov = ovFile.exists() ? BitmapFactory.decodeFile(ovFile.getAbsolutePath()) : null;
            annotateView.setPageBitmaps(cached, ov);
            prefetchPdfNeighbors(targetIdx, seq);
            return;
        }

        // 2. Render first page immediately so zoom-in shows the title page cleanly, then preload batch
        int totalPages = pdfRenderer.getPageCount();
        int batchTarget = Math.min(totalPages, 20);
        pdfExec.execute(() -> {
            if (seq != pdfRenderSeq) return;
            Bitmap curBmp;
            synchronized (pdfLock) {
                if (pdfRenderer == null || seq != pdfRenderSeq) { hideCanvasLoading(); return; }
                curBmp = renderPdfPageLocked(targetIdx, 1150);
            }
            if (curBmp == null || seq != pdfRenderSeq) { hideCanvasLoading(); return; }
            putPdfCache(targetIdx, curBmp, targetIdx);
            File ovFile = new File(overlayDir(), docId + "_p" + targetIdx + ".png");
            Bitmap ov = ovFile.exists() ? BitmapFactory.decodeFile(ovFile.getAbsolutePath()) : null;
            runOnUiThread(() -> {
                if (seq != pdfRenderSeq) return;
                annotateView.setPageBitmaps(curBmp, ov);
            });
            int loaded = 1;
            if (batchTarget > 1) {
                try { Thread.sleep(280); } catch (InterruptedException ignored) {}
                if (seq != pdfRenderSeq) return;
                showCanvasLoading(loaded, batchTarget);
            }
            for (int dist = 1; dist < totalPages && loaded < batchTarget; dist++) {
                if (seq != pdfRenderSeq) return;
                int[] candidates = {targetIdx + dist, targetIdx - dist};
                for (int idx : candidates) {
                    if (seq != pdfRenderSeq || loaded >= batchTarget) break;
                    if (idx < 0 || idx >= totalPages) continue;
                    synchronized (pdfCacheLock) {
                        if (pdfPreviewCache.containsKey(idx)) continue;
                        if (pdfCacheBytes >= CACHE_RAM_BUDGET_BYTES) break;
                    }
                    Bitmap b = null;
                    synchronized (pdfLock) {
                        if (pdfRenderer == null || idx < 0 || idx >= pdfRenderer.getPageCount()) continue;
                        try { b = renderPdfPageLocked(idx, 1150); } catch (Exception ignored) {}
                    }
                    if (b != null && seq == pdfRenderSeq) {
                        putPdfCache(idx, b, targetIdx);
                        loaded++;
                        showCanvasLoading(loaded, batchTarget);
                    }
                }
            }
            hideCanvasLoading();
            prefetchPdfNeighbors(targetIdx, seq);
        });
    }

    private void stepPdf(int d) {
        if (pdfRenderer == null) return;
        int n = pdfPageIdx + d;
        if (n < 0 || n >= pdfRenderer.getPageCount()) return;
        saveCurrentOverlay();
        pdfPageIdx = n;
        renderCurrentPdfPage();
    }

    private void stepImage(int d) {
        if (imageDocs.isEmpty()) return;
        int n = imageIdx + d;
        if (n < 0 || n >= imageDocs.size()) return;
        saveCurrentOverlay();
        imageIdx = n;
        renderCurrentImage();
    }

    private void hideKeyboard() {
        if (inlineEdit != null) {
            android.view.inputmethod.InputMethodManager imm =
                    (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.hideSoftInputFromWindow(inlineEdit.getWindowToken(), 0);
            inlineEdit.clearFocus();
        }
    }

    private void showSaveDialog() {
        hideKeyboard();
        AppleSheet sheet = new AppleSheet(root, tr("Сохранение и экспорт", "Save & Export"));
        sheet.addActionRow(tr("↗ Экспорт в PDF", "↗ Export to PDF"), Color.WHITE, () -> {
            sheet.dismiss();
            exportAsPdf();
        });
        sheet.addActionRow(tr("↗ Экспорт страницы (PNG)", "↗ Export Page (PNG)"), Color.WHITE, () -> {
            sheet.dismiss();
            exportScreenshot(annotateView.captureScreenshot());
        });
        sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#8E8E93"), sheet::dismiss);
        sheet.show();
    }

    private void exportAsPdf() {
        saveCurrentOverlay();
        new Thread(() -> {
            try {
                PdfDocument outDoc = new PdfDocument();
                if ("pdf".equals(currentKind) && pdfRenderer != null) {
                    int count = pdfRenderer.getPageCount();
                    showCanvasLoading(tr("Экспорт в PDF… ", "Exporting PDF… "), 0, count);
                    for (int i = 0; i < count; i++) {
                        showCanvasLoading(tr("Экспорт в PDF… ", "Exporting PDF… "), i + 1, count);
                        int pw, ph;
                        Bitmap pb;
                        synchronized (pdfLock) {
                            PdfRenderer.Page page = pdfRenderer.openPage(i);
                            try {
                                pw = page.getWidth();
                                ph = page.getHeight();
                                float scale = Math.min(2.0f, 1600f / Math.max(1, pw));
                                pb = Bitmap.createBitmap(Math.round(pw * scale), Math.round(ph * scale), Bitmap.Config.ARGB_8888);
                                pb.eraseColor(Color.WHITE);
                                page.render(pb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                            } finally {
                                page.close();
                            }
                        }

                        PdfDocument.Page outPage = outDoc.startPage(new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create());
                        Canvas c = outPage.getCanvas();
                        c.drawBitmap(pb, null, new Rect(0, 0, pw, ph), new Paint(Paint.FILTER_BITMAP_FLAG));
                        pb.recycle();

                        File ov = new File(overlayDir(), currentDocId + "_p" + i + ".png");
                        if (ov.exists()) {
                            Bitmap ob = BitmapFactory.decodeFile(ov.getAbsolutePath());
                            if (ob != null) {
                                c.drawBitmap(ob, null, new Rect(0, 0, pw, ph), new Paint(Paint.FILTER_BITMAP_FLAG));
                                ob.recycle();
                            }
                        }
                        outDoc.finishPage(outPage);
                    }
                } else {
                    // Photo or Book page -> convert cleanly to PDF!
                    Bitmap comp = annotateView.captureScreenshot();
                    if (comp == null) { outDoc.close(); hideCanvasLoading(); return; }
                    int pw = comp.getWidth(), ph = comp.getHeight();
                    PdfDocument.Page outPage = outDoc.startPage(new PdfDocument.PageInfo.Builder(pw, ph, 1).create());
                    outPage.getCanvas().drawBitmap(comp, 0, 0, new Paint(Paint.FILTER_BITMAP_FLAG));
                    outDoc.finishPage(outPage);
                    comp.recycle();
                }
                File tmp = new File(getCacheDir(), "export.pdf");
                try (FileOutputStream fos = new FileOutputStream(tmp)) { outDoc.writeTo(fos); }
                outDoc.close();
                pendingExportFile = tmp;
                String base = currentName != null ? currentName.replaceFirst("\\.[^.]+$", "") : "document";
                String suggested = base + "_edited.pdf";
                runOnUiThread(() -> {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("application/pdf");
                    i.putExtra(Intent.EXTRA_TITLE, suggested);
                    startActivityForResult(i, REQ_SAVE_PDF);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Ошибка PDF: " + e.getMessage(), Toast.LENGTH_LONG).show());
                hideCanvasLoading();
            }
        }).start();
    }

    private void exportScreenshot(Bitmap bmp) {
        if (bmp == null) return;
        showCanvasLoading(tr("Экспорт страницы… ", "Exporting page… "), 1, 1);
        new Thread(() -> {
            try {
                File tmp = new File(getCacheDir(), "screenshot.png");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, fos);
                }
                bmp.recycle();
                pendingExportFile = tmp;
                String base = currentName != null ? currentName.replaceFirst("\\.[^.]+$", "") : "page";
                String suggested = base + "_screenshot.png";
                runOnUiThread(() -> {
                    Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    i.addCategory(Intent.CATEGORY_OPENABLE);
                    i.setType("image/png");
                    i.putExtra(Intent.EXTRA_TITLE, suggested);
                    startActivityForResult(i, REQ_SAVE_IMAGE);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Ошибка скриншота: " + e.getMessage(), Toast.LENGTH_LONG).show());
                hideCanvasLoading();
            }
        }).start();
    }

    private final Map<String, Bitmap> bookOverlayCache = new HashMap<>();
    private final android.os.Handler saveHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable pendingSaveRunnable = this::saveCurrentOverlay;

    private void scheduleSaveOverlay() {
        saveHandler.removeCallbacks(pendingSaveRunnable);
        saveHandler.postDelayed(pendingSaveRunnable, 650);
    }

    private void saveCurrentOverlay() {
        saveHandler.removeCallbacks(pendingSaveRunnable);
        if (currentDocId == null || annotateView == null) return;
        final Bitmap bmp = annotateView.getOverlayBitmap();
        if (bmp == null) return;
        final Bitmap copy = bmp.copy(Bitmap.Config.ARGB_8888, false);
        final String key = "pdf".equals(currentKind) ? ("p" + pdfPageIdx)
                : ("book".equals(currentKind) ? ("ch" + currentChapterIdx + "_p" + bookPageView.getCurrentPage()) : "img");
        if ("book".equals(currentKind)) {
            bookOverlayCache.put(currentDocId + "_" + key, bmp.copy(Bitmap.Config.ARGB_8888, false));
            if (bookPageView != null) bookPageView.invalidate();
        }
        final File ov = new File(overlayDir(), currentDocId + "_" + key + ".png");
        new Thread(() -> {
            try (FileOutputStream fos = new FileOutputStream(ov)) {
                copy.compress(Bitmap.CompressFormat.PNG, 90, fos);
            } catch (Exception ignored) {
            } finally {
                copy.recycle();
            }
        }).start();
    }

    private void exportCurrentDoc() {
        saveCurrentOverlay();
        new Thread(() -> {
            try {
                if ("pdf".equals(currentKind) && pdfRenderer != null) {
                    PdfDocument outDoc = new PdfDocument();
                    int count = pdfRenderer.getPageCount();
                    for (int i = 0; i < count; i++) {
                        int pw, ph;
                        Bitmap pb;
                        synchronized (pdfLock) {
                            PdfRenderer.Page page = pdfRenderer.openPage(i);
                            try {
                                pw = page.getWidth();
                                ph = page.getHeight();
                                float scale = Math.min(2.0f, 1600f / Math.max(1, pw));
                                pb = Bitmap.createBitmap(Math.round(pw * scale), Math.round(ph * scale), Bitmap.Config.ARGB_8888);
                                pb.eraseColor(Color.WHITE);
                                page.render(pb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                            } finally {
                                page.close();
                            }
                        }

                        PdfDocument.Page outPage = outDoc.startPage(new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create());
                        Canvas c = outPage.getCanvas();
                        c.drawBitmap(pb, null, new Rect(0, 0, pw, ph), new Paint(Paint.FILTER_BITMAP_FLAG));
                        pb.recycle();

                        File ov = new File(overlayDir(), currentDocId + "_p" + i + ".png");
                        if (ov.exists()) {
                            Bitmap ob = BitmapFactory.decodeFile(ov.getAbsolutePath());
                            if (ob != null) {
                                c.drawBitmap(ob, null, new Rect(0, 0, pw, ph), new Paint(Paint.FILTER_BITMAP_FLAG));
                                ob.recycle();
                            }
                        }
                        outDoc.finishPage(outPage);
                    }
                    File tmp = new File(getCacheDir(), "export.pdf");
                    try (FileOutputStream fos = new FileOutputStream(tmp)) { outDoc.writeTo(fos); }
                    outDoc.close();
                    pendingExportFile = tmp;
                    String suggested = currentName.replaceFirst("\\.pdf$", "") + "_edited.pdf";
                    runOnUiThread(() -> {
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("application/pdf");
                        i.putExtra(Intent.EXTRA_TITLE, suggested);
                        startActivityForResult(i, REQ_SAVE_PDF);
                    });
                } else if ("image".equals(currentKind) && currentFile != null) {
                    Bitmap orig = BitmapFactory.decodeFile(currentFile.getAbsolutePath());
                    Bitmap merged = orig.copy(Bitmap.Config.ARGB_8888, true);
                    orig.recycle();
                    Canvas c = new Canvas(merged);
                    Bitmap ov = annotateView.getOverlayBitmap();
                    if (ov != null) c.drawBitmap(ov, null, new Rect(0, 0, merged.getWidth(), merged.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
                    File tmp = new File(getCacheDir(), "export.png");
                    try (FileOutputStream fos = new FileOutputStream(tmp)) { merged.compress(Bitmap.CompressFormat.PNG, 95, fos); }
                    merged.recycle();
                    pendingExportFile = tmp;
                    String suggested = currentName.replaceFirst("\\.[^.]+$", "") + "_edited.png";
                    runOnUiThread(() -> {
                        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                        i.addCategory(Intent.CATEGORY_OPENABLE);
                        i.setType("image/png");
                        i.putExtra(Intent.EXTRA_TITLE, suggested);
                        startActivityForResult(i, REQ_SAVE_IMAGE);
                    });
                }
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Ошибка экспорта: " + e.getMessage(), Toast.LENGTH_LONG).show());
                hideCanvasLoading();
            }
        }).start();
    }

    private void importAndOpenUri(Uri uri) {
        new Thread(() -> {
            try {
                String name = queryDisplayName(uri);
                if (!isSupportedFile(name)) {
                    runOnUiThread(() -> {
                        AppleSheet sheet = new AppleSheet(root, tr("Формат не поддерживается", "Unsupported Format"));
                        sheet.addSectionLabel(tr("Поддерживаемые форматы: EPUB, FB2, TXT, PDF, JPG, PNG, WEBP", "Supported: EPUB, FB2, TXT, PDF, JPG, PNG, WEBP"));
                        sheet.addActionRow(tr("Понятно", "OK"), Color.WHITE, sheet::dismiss);
                        sheet.show();
                    });
                    return;
                }
                String safeName = name.replaceAll("[^a-zA-Z0-9а-яА-ЯёЁ._ -]", "_");
                String low = safeName.toLowerCase();
                if ((low.endsWith(".zip") || low.endsWith(".cbz")) && !low.endsWith(".fb2.zip")) {
                    importZipArchive(uri, safeName);
                    return;
                }
                String docId = md5Short(uri.toString() + ":" + safeName);
                File dest = new File(libDir(), docId + "__" + safeName);
                try (InputStream is = getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(dest)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                }
                // Auto-extract real book title from EPUB/FB2 metadata if available
                if ("book".equals(fileKind(safeName))) {
                    String metaTitle = BookParser.extractTitle(dest, safeName);
                    if (metaTitle != null && !metaTitle.isEmpty()) {
                        prefs.edit().putString("title_" + docId, metaTitle).apply();
                    }
                }
                final String addedFileName = dest.getName();
                final String addedTitle = prefs.getString("title_" + docId, safeName);
                runOnUiThread(() -> {
                    refreshLibrary();
                    showBookAddedModal(addedFileName, addedTitle);
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Ошибка открытия: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
    }

    private void importZipArchive(Uri uri, String archiveName) throws Exception {
        File tmpZip = new File(getCacheDir(), "import_" + System.currentTimeMillis() + ".zip");
        try (InputStream is = getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(tmpZip)) {
            byte[] buf = new byte[16384];
            int n;
            while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
        }

        List<String> extractedBooks = new ArrayList<>();
        List<String> extractedTitles = new ArrayList<>();
        List<java.util.zip.ZipEntry> imageEntries = new ArrayList<>();

        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(tmpZip)) {
            java.util.Enumeration<? extends java.util.zip.ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                java.util.zip.ZipEntry ze = en.nextElement();
                if (ze.isDirectory()) continue;
                String enName = ze.getName();
                if (enName.startsWith("__MACOSX/") || enName.contains("/._")) continue;
                String base = enName.contains("/") ? enName.substring(enName.lastIndexOf('/') + 1) : enName;
                String low = base.toLowerCase();
                if (low.endsWith(".epub") || low.endsWith(".fb2") || low.endsWith(".txt") || low.endsWith(".pdf")) {
                    String safe = base.replaceAll("[^a-zA-Z0-9а-яА-ЯёЁ._ -]", "_");
                    String docId = md5Short(archiveName + ":" + enName + ":" + ze.getSize());
                    File dest = new File(libDir(), docId + "__" + safe);
                    try (InputStream zis = zf.getInputStream(ze);
                         FileOutputStream fos = new FileOutputStream(dest)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                    }
                    if ("book".equals(fileKind(safe))) {
                        String metaTitle = BookParser.extractTitle(dest, safe);
                        if (metaTitle != null && !metaTitle.isEmpty()) {
                            prefs.edit().putString("title_" + docId, metaTitle).apply();
                        }
                    }
                    extractedBooks.add(dest.getName());
                    extractedTitles.add(prefs.getString("title_" + docId, safe));
                } else if (low.endsWith(".jpg") || low.endsWith(".jpeg") || low.endsWith(".png") || low.endsWith(".webp")) {
                    imageEntries.add(ze);
                }
            }

            if (!extractedBooks.isEmpty()) {
                runOnUiThread(() -> {
                    refreshLibrary();
                    if (extractedBooks.size() == 1) {
                        showBookAddedModal(extractedBooks.get(0), extractedTitles.get(0));
                    } else {
                        Toast.makeText(this, tr("Добавлено из архива: ", "Added from archive: ") + extractedBooks.size(), Toast.LENGTH_LONG).show();
                    }
                });
            } else if (!imageEntries.isEmpty()) {
                imageEntries.sort((a, b) -> a.getName().compareToIgnoreCase(b.getName()));
                String bookTitle = archiveName.replaceFirst("\\.[^.]+$", "");
                String safePdf = bookTitle.replaceAll("[^a-zA-Z0-9а-яА-ЯёЁ._ -]", "_") + ".pdf";
                String docId = md5Short(uri.toString() + ":" + System.currentTimeMillis());
                File destPdf = new File(libDir(), docId + "__" + safePdf);
                android.graphics.pdf.PdfDocument pdf = new android.graphics.pdf.PdfDocument();
                int pageNum = 1;
                for (java.util.zip.ZipEntry ze : imageEntries) {
                    Bitmap bmp = null;
                    try (InputStream zis = zf.getInputStream(ze)) {
                        bmp = BitmapFactory.decodeStream(zis);
                    } catch (Exception ignored) {}
                    if (bmp == null) continue;
                    int maxDim = 1600;
                    int w = bmp.getWidth(), h = bmp.getHeight();
                    if (w > maxDim || h > maxDim) {
                        float sc = maxDim / (float) Math.max(w, h);
                        Bitmap scaled = Bitmap.createScaledBitmap(bmp, Math.max(1, Math.round(w * sc)), Math.max(1, Math.round(h * sc)), true);
                        bmp.recycle();
                        bmp = scaled;
                    }
                    android.graphics.pdf.PdfDocument.PageInfo pi =
                            new android.graphics.pdf.PdfDocument.PageInfo.Builder(bmp.getWidth(), bmp.getHeight(), pageNum++).create();
                    android.graphics.pdf.PdfDocument.Page page = pdf.startPage(pi);
                    page.getCanvas().drawBitmap(bmp, 0, 0, null);
                    pdf.finishPage(page);
                    bmp.recycle();
                }
                try (FileOutputStream fos = new FileOutputStream(destPdf)) {
                    pdf.writeTo(fos);
                }
                pdf.close();
                prefs.edit().putString("title_" + docId, bookTitle).apply();
                final String addedFn = destPdf.getName();
                runOnUiThread(() -> {
                    refreshLibrary();
                    showBookAddedModal(addedFn, bookTitle);
                });
            } else {
                runOnUiThread(() -> Toast.makeText(this,
                        tr("В архиве не найдено книг, PDF или картинок", "No books, PDF or images found in archive"),
                        Toast.LENGTH_LONG).show());
            }
        } finally {
            tmpZip.delete();
        }
    }

    private void showBookAddedModal(String fileName, String title) {
        FrameLayout modalBg = new FrameLayout(this);
        modalBg.setBackgroundColor(appBeige ? Color.argb(135, 43, 35, 24) : Color.argb(165, 0, 0, 0));
        modalBg.setClickable(true);
        modalBg.setElevation(dp(24));

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setBackground(pillBg(
                appBeige ? Color.parseColor("#F4ECE0") : Color.parseColor("#181A22"),
                26,
                appBeige ? Color.argb(45, 43, 35, 24) : Color.argb(45, 255, 255, 255)));
        card.setPadding(dp(28), dp(26), dp(28), dp(26));
        card.setClickable(true);

        ImageView coverIv = new ImageView(this);
        coverIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        coverIv.setBackground(pillBg(
                appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#22252C"),
                16,
                appBeige ? Color.argb(40, 43, 35, 24) : Color.argb(35, 255, 255, 255)));
        coverIv.setClipToOutline(true);
        coverIv.setElevation(dp(8));
        LinearLayout.LayoutParams cLp = new LinearLayout.LayoutParams(dp(190), dp(266));
        cLp.bottomMargin = dp(18);
        card.addView(coverIv, cLp);

        DocItem targetItem = null;
        for (DocItem it : visibleDocs) {
            if (it.fileName.equals(fileName)) { targetItem = it; break; }
        }
        if (targetItem == null) {
            targetItem = new DocItem();
            targetItem.fileName = fileName;
            targetItem.name = title != null ? title : fileName;
            targetItem.kind = fileKind(fileName);
        }
        Bitmap instantFallback = renderBookCoverBitmap(new File(libDir(), fileName), fileName, targetItem.name);
        coverIv.setImageBitmap(instantFallback);
        loadCoverAsync(targetItem, coverIv);

        TextView titleTv = new TextView(this);
        titleTv.setText(title != null ? title : fileName);
        titleTv.setTextColor(appBeige ? Color.parseColor("#2B2318") : Color.WHITE);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
        titleTv.setTypeface(Typeface.DEFAULT_BOLD);
        titleTv.setGravity(Gravity.CENTER);
        titleTv.setMaxLines(3);
        titleTv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(dp(290), ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.bottomMargin = dp(22);
        card.addView(titleTv, tLp);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);

        final DocItem openTarget = targetItem;
        Button openBtn = makeBtn(tr("Открыть", "Open"),
                appBeige ? Color.parseColor("#A68665") : Color.WHITE,
                appBeige ? Color.parseColor("#FFFDF8") : Color.parseColor("#0E0F12"));
        openBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        LinearLayout.LayoutParams oLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        oLp.rightMargin = dp(10);
        openBtn.setOnClickListener(v -> {
            root.removeView(modalBg);
            if (openTarget != null) openDocItem(openTarget);
        });
        btnRow.addView(openBtn, oLp);

        Button libBtn = makeBtn(tr("Библиотека", "Library"),
                appBeige ? Color.parseColor("#E4D8C3") : Color.parseColor("#2A2D38"),
                appBeige ? Color.parseColor("#2B2318") : Color.WHITE);
        libBtn.setPadding(dp(16), dp(12), dp(16), dp(12));
        libBtn.setOnClickListener(v -> root.removeView(modalBg));
        btnRow.addView(libBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        card.addView(btnRow, new LinearLayout.LayoutParams(dp(290), ViewGroup.LayoutParams.WRAP_CONTENT));

        modalBg.setOnClickListener(v -> root.removeView(modalBg));
        modalBg.addView(card, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        root.addView(modalBg, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private String queryDisplayName(Uri uri) {
        String name = "document";
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && c.getString(idx) != null) name = c.getString(idx);
            }
        } catch (Exception ignored) {}
        return name;
    }

    private static String md5Short(String s) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes());
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) { return String.valueOf(Math.abs(s.hashCode())); }
    }

    private void showCombineImagesSheet(List<Uri> uris) {
        AppleSheet sheet = new AppleSheet(root, tr("Выбрано фото: ", "Selected Photos: ") + uris.size());
        android.widget.EditText et = new android.widget.EditText(this);
        et.setText(tr("Фотоальбом", "Photo Book"));
        et.setHint(tr("Название книги", "Book Title"));
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(Color.parseColor("#8E8E93"));
        et.setSingleLine(true);
        et.setBackground(pillBg(Color.parseColor("#22252C"), 12, Color.argb(40, 255, 255, 255)));
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        sheet.getContent().addView(et, lp);

        sheet.addActionRow(tr("Объединить в одну книгу (PDF)", "Combine into One Book (PDF)"), Color.WHITE, () -> {
            String title = et.getText().toString().trim();
            if (title.isEmpty()) title = tr("Фотоальбом", "Photo Book");
            sheet.dismiss();
            combineImagesIntoPdfBook(uris, title);
        });
        sheet.addActionRow(tr("Добавить по отдельности", "Add Separately"), Color.parseColor("#D1D5DB"), () -> {
            sheet.dismiss();
            for (Uri u : uris) importAndOpenUri(u);
        });
        sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#FF453A"), sheet::dismiss);
        sheet.show();
    }

    private void combineImagesIntoPdfBook(List<Uri> uris, String bookTitle) {
        new Thread(() -> {
            PdfDocument pdfDoc = new PdfDocument();
            try {
                int pageNum = 1;
                for (Uri u : uris) {
                    Bitmap bmp = null;
                    try (InputStream is = getContentResolver().openInputStream(u)) {
                        if (is != null) {
                            BitmapFactory.Options o1 = new BitmapFactory.Options();
                            o1.inJustDecodeBounds = true;
                            byte[] raw = readStreamBytes(is);
                            BitmapFactory.decodeByteArray(raw, 0, raw.length, o1);
                            int sample = 1;
                            while (o1.outWidth / sample > 1600 || o1.outHeight / sample > 1600) sample *= 2;
                            BitmapFactory.Options o2 = new BitmapFactory.Options();
                            o2.inSampleSize = sample;
                            bmp = BitmapFactory.decodeByteArray(raw, 0, raw.length, o2);
                        }
                    }
                    if (bmp == null) continue;
                    int pw = Math.max(1, bmp.getWidth());
                    int ph = Math.max(1, bmp.getHeight());
                    PdfDocument.PageInfo info = new PdfDocument.PageInfo.Builder(pw, ph, pageNum++).create();
                    PdfDocument.Page page = pdfDoc.startPage(info);
                    page.getCanvas().drawColor(Color.WHITE);
                    page.getCanvas().drawBitmap(bmp, 0, 0, null);
                    pdfDoc.finishPage(page);
                    bmp.recycle();
                }
                if (pageNum > 1) {
                    String safeTitle = bookTitle.replaceAll("[/\\\\:*?\"<>|]", "_");
                    String docId = Long.toHexString(System.currentTimeMillis());
                    File dest = new File(libDir(), docId + "__" + safeTitle + ".pdf");
                    try (FileOutputStream fos = new FileOutputStream(dest)) {
                        pdfDoc.writeTo(fos);
                    }
                    prefs.edit().putString("title_" + docId, bookTitle).apply();
                    final String addedFn = dest.getName();
                    final String addedT = bookTitle;
                    runOnUiThread(() -> {
                        refreshLibrary();
                        showBookAddedModal(addedFn, addedT);
                    });
                }
            } catch (Exception ignored) {
            } finally {
                pdfDoc.close();
            }
        }).start();
    }

    private static byte[] readStreamBytes(InputStream is) throws Exception {
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[16384];
        int n;
        while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
        return bos.toByteArray();
    }

    private static final int REQ_PICK_BOOK_PHOTOS = 1004;
    private final List<Uri> pendingBookPhotos = new ArrayList<>();

    private void showPhotoBookBuilderSheet() {
        AppleSheet sheet = new AppleSheet(root,
                tr("Книга из фото (", "Photo Book (") + pendingBookPhotos.size() + ")");

        android.widget.EditText et = new android.widget.EditText(this);
        et.setText(tr("Фотоальбом", "Photo Book"));
        et.setHint(tr("Название книги", "Book Title"));
        et.setTextColor(Color.WHITE);
        et.setHintTextColor(Color.parseColor("#8E8E93"));
        et.setSingleLine(true);
        et.setBackground(pillBg(Color.parseColor("#22252C"), 12, Color.argb(40, 255, 255, 255)));
        et.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        sheet.getContent().addView(et, lp);

        sheet.addActionRow(tr("+ Выбрать фото", "+ Pick Photos"), Color.WHITE, () -> {
            sheet.dismiss();
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("image/*");
            i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            startActivityForResult(i, REQ_PICK_BOOK_PHOTOS);
        });

        if (!pendingBookPhotos.isEmpty()) {
            sheet.addActionRow(tr("✓ Создать книгу (", "✓ Create Book (") + pendingBookPhotos.size() + ")", Color.parseColor("#34C759"), () -> {
                String title = et.getText().toString().trim();
                if (title.isEmpty()) title = tr("Фотоальбом", "Photo Book");
                List<Uri> copy = new ArrayList<>(pendingBookPhotos);
                pendingBookPhotos.clear();
                sheet.dismiss();
                combineImagesIntoPdfBook(copy, title);
            });
        }

        sheet.addActionRow(tr("Отмена", "Cancel"), Color.parseColor("#FF453A"), () -> {
            pendingBookPhotos.clear();
            sheet.dismiss();
        });
        sheet.show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_SAVE_PDF || requestCode == REQ_SAVE_IMAGE) hideCanvasLoading();
        if (resultCode != RESULT_OK || data == null) return;
        if (requestCode == REQ_PICK_BOOK_PHOTOS) {
            if (data.getClipData() != null) {
                android.content.ClipData cd = data.getClipData();
                for (int i = 0; i < cd.getItemCount(); i++) {
                    Uri u = cd.getItemAt(i).getUri();
                    if (u != null) pendingBookPhotos.add(u);
                }
            } else if (data.getData() != null) {
                pendingBookPhotos.add(data.getData());
            }
            showPhotoBookBuilderSheet();
            return;
        }
        if (requestCode == REQ_OPEN_FILE) {
            if (data.getClipData() != null) {
                android.content.ClipData cd = data.getClipData();
                List<Uri> uris = new ArrayList<>();
                boolean allImages = cd.getItemCount() >= 2;
                for (int i = 0; i < cd.getItemCount(); i++) {
                    Uri u = cd.getItemAt(i).getUri();
                    if (u != null) {
                        uris.add(u);
                        String mt = getContentResolver().getType(u);
                        String fn = queryDisplayName(u);
                        boolean isImg = (mt != null && mt.startsWith("image/")) || "image".equals(fileKind(fn != null ? fn : ""));
                        if (!isImg) allImages = false;
                    }
                }
                if (allImages && uris.size() >= 2) {
                    showCombineImagesSheet(uris);
                } else {
                    for (Uri u : uris) importAndOpenUri(u);
                }
            } else if (data.getData() != null) {
                importAndOpenUri(data.getData());
            }
            return;
        }
        Uri uri = data.getData();
        if (uri == null) return;
        if ((requestCode == REQ_SAVE_PDF || requestCode == REQ_SAVE_IMAGE) && pendingExportFile != null) {
            File src = pendingExportFile;
            pendingExportFile = null;
            new Thread(() -> {
                try (InputStream is = new FileInputStream(src);
                     OutputStream os = getContentResolver().openOutputStream(uri)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                    os.flush();
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Ошибка сохранения: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }

    @Override
    public void onBackPressed() {
        if (canvasView.getVisibility() == View.VISIBLE && annotateView.isEditMode()) {
            saveCurrentOverlay();
            setCanvasEditMode(false);
            return;
        }
        if (libraryView.getVisibility() != View.VISIBLE) {
            if (voiceReader != null) voiceReader.stop();
            if (canvasView.getVisibility() == View.VISIBLE) saveCurrentOverlay();
            showScreen(0);
            refreshLibrary();
            return;
        }
        super.onBackPressed();
    }

    private void closePdf() {
        pdfRenderSeq++;
        synchronized (pdfCacheLock) {
            pdfPreviewCache.clear();
            pdfCacheBytes = 0L;
        }
        synchronized (pdfLock) {
            try { if (pdfRenderer != null) pdfRenderer.close(); } catch (Exception ignored) {}
            try { if (pdfPfd != null) pdfPfd.close(); } catch (Exception ignored) {}
            pdfRenderer = null;
            pdfPfd = null;
        }
    }

    @Override
    protected void onDestroy() {
        if (voiceReader != null) voiceReader.destroy();
        closePdf();
        super.onDestroy();
    }
}
