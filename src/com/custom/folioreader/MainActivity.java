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
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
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
import java.util.List;

public class MainActivity extends Activity {
    private static final int REQ_OPEN_FILE = 1001;
    private static final int REQ_SAVE_PDF = 1002;
    private static final int REQ_SAVE_IMAGE = 1003;

    private FrameLayout root;
    private LinearLayout libraryView;
    private FrameLayout bookView;
    private FrameLayout canvasView;

    // Library
    private ListView libList;
    private TextView emptyView;
    private String libFilter = "all";
    private final List<DocItem> visibleDocs = new ArrayList<>();
    private LibraryAdapter libAdapter;

    // Book Reader
    private BookPageView bookPageView;
    private LinearLayout bookTopBar, bookBotBar;
    private TextView bookTitleTxt, bookPageLbl;
    private JSONArray currentChapters;
    private int currentChapterIdx = 0;

    // PDF / Image Reader & Annotator
    private AnnotateView annotateView;
    private LinearLayout canvasTopPill, canvasEditTopPill, canvasReadBotPill;
    private HorizontalScrollView canvasBotDock;
    private TextView canvasTitleTxt, pdfPageLbl;
    private final List<Button> toolButtons = new ArrayList<>();
    private final float[] SIZES = {1.5f, 3f, 5f, 8f, 13f};
    private final String[] SIZE_LABELS = {"XXS", "XS", "S", "M", "L"};
    private int sizeIdx = 1;
    private ParcelFileDescriptor pdfPfd;
    private PdfRenderer pdfRenderer;
    private int pdfPageIdx = 0;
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

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#111216"));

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
        libraryView.setBackgroundColor(Color.parseColor("#111216"));

        // Header
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(24), dp(22), dp(24), dp(14));

        TextView title = new TextView(this);
        title.setText("Библиотека");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f);
        title.setTypeface(Typeface.SERIF, Typeface.BOLD);
        header.addView(title, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button addBtn = makeBtn("+ Открыть файл", Color.parseColor("#F5F5F7"), Color.parseColor("#111216"));
        addBtn.setOnClickListener(v -> {
            Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("*/*");
            startActivityForResult(i, REQ_OPEN_FILE);
        });
        header.addView(addBtn);
        libraryView.addView(header);

        // Filter pills
        HorizontalScrollView filterScroll = new HorizontalScrollView(this);
        filterScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout filters = new LinearLayout(this);
        filters.setOrientation(LinearLayout.HORIZONTAL);
        filters.setPadding(dp(24), dp(2), dp(24), dp(12));
        String[][] fDefs = {
                {"all", "Все"},
                {"book", "Книги (EPUB · FB2 · TXT)"},
                {"pdf", "PDF"},
                {"image", "Фото"}
        };
        List<Button> filterBtns = new ArrayList<>();
        for (String[] fd : fDefs) {
            Button fb = makeBtn(fd[1], Color.parseColor("#1E2028"), Color.parseColor("#D1D5DB"));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(8);
            fb.setLayoutParams(lp);
            fb.setOnClickListener(v -> {
                libFilter = fd[0];
                for (Button x : filterBtns) {
                    boolean active = x == fb;
                    x.setBackground(pillBg(active ? Color.WHITE : Color.parseColor("#1E2028"), 20, 0));
                    x.setTextColor(active ? Color.parseColor("#111216") : Color.parseColor("#D1D5DB"));
                }
                refreshLibrary();
            });
            filterBtns.add(fb);
            filters.addView(fb);
        }
        filterBtns.get(0).setBackground(pillBg(Color.WHITE, 20, 0));
        filterBtns.get(0).setTextColor(Color.parseColor("#111216"));
        filterScroll.addView(filters);
        libraryView.addView(filterScroll);

        // Numbered List
        libList = new ListView(this);
        libList.setDivider(null);
        libList.setDividerHeight(dp(8));
        libList.setPadding(dp(20), dp(4), dp(20), dp(24));
        libList.setClipToPadding(false);
        libAdapter = new LibraryAdapter();
        libList.setAdapter(libAdapter);
        libList.setOnItemClickListener((p, v, pos, id) -> openDocItem(visibleDocs.get(pos)));
        libList.setOnItemLongClickListener((p, v, pos, id) -> {
            DocItem item = visibleDocs.get(pos);
            new AlertDialog.Builder(this)
                    .setTitle(item.name)
                    .setMessage("Удалить файл из библиотеки?")
                    .setPositiveButton("Удалить", (d, w) -> {
                        new File(libDir(), item.fileName).delete();
                        refreshLibrary();
                    })
                    .setNegativeButton("Отмена", null)
                    .show();
            return true;
        });
        libraryView.addView(libList, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        emptyView = new TextView(this);
        emptyView.setText("Библиотека пуста\nНажмите «+ Открыть файл», чтобы добавить книгу, PDF или фото");
        emptyView.setTextColor(Color.parseColor("#8E8E93"));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(dp(32), dp(64), dp(32), dp(64));
        emptyView.setVisibility(View.GONE);
        libraryView.addView(emptyView);
    }

    private class LibraryAdapter extends BaseAdapter {
        @Override public int getCount() { return visibleDocs.size(); }
        @Override public Object getItem(int i) { return visibleDocs.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override
        public View getView(int pos, View convertView, ViewGroup parent) {
            DocItem item = visibleDocs.get(pos);
            LinearLayout row = new LinearLayout(MainActivity.this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(14), dp(16), dp(14));
            row.setBackground(pillBg(Color.parseColor("#1A1C23"), 16, Color.argb(20, 255, 255, 255)));

            // Number (1., 2., 3. ...)
            TextView num = new TextView(MainActivity.this);
            num.setText((pos + 1) + ".");
            num.setTextColor(Color.parseColor("#8E8E93"));
            num.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            num.setTypeface(Typeface.DEFAULT_BOLD);
            num.setMinWidth(dp(30));
            row.addView(num);

            // Mini book cover badge
            String ext = item.name.contains(".")
                    ? item.name.substring(item.name.lastIndexOf('.') + 1).toUpperCase()
                    : item.kind.toUpperCase();
            if (ext.length() > 4) ext = ext.substring(0, 4);
            int badgeCol = "pdf".equals(item.kind) ? Color.parseColor("#DC2626")
                    : ("image".equals(item.kind) ? Color.parseColor("#0D9488") : Color.parseColor("#4F46E5"));
            TextView cover = new TextView(MainActivity.this);
            cover.setText(ext);
            cover.setTextColor(Color.WHITE);
            cover.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f);
            cover.setTypeface(Typeface.DEFAULT_BOLD);
            cover.setGravity(Gravity.CENTER);
            cover.setBackground(pillBg(badgeCol, 8, 0));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(dp(44), dp(56));
            clp.rightMargin = dp(14);
            row.addView(cover, clp);

            // Title & meta
            LinearLayout info = new LinearLayout(MainActivity.this);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView tvName = new TextView(MainActivity.this);
            tvName.setText(item.name);
            tvName.setTextColor(Color.WHITE);
            tvName.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
            tvName.setTypeface(Typeface.DEFAULT_BOLD);
            tvName.setSingleLine(true);
            info.addView(tvName);

            TextView tvMeta = new TextView(MainActivity.this);
            tvMeta.setText(ext + " · " + item.sizeKb + " КБ");
            tvMeta.setTextColor(Color.parseColor("#8E8E93"));
            tvMeta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            info.addView(tvMeta);
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            TextView chev = new TextView(MainActivity.this);
            chev.setText("›");
            chev.setTextColor(Color.parseColor("#636366"));
            chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f);
            row.addView(chev);
            return row;
        }
    }

    // --- 2. NATIVE 3D BOOK READER (APPLE BOOKS STYLE) ---
    private void buildBookView() {
        bookView = new FrameLayout(this);

        bookPageView = new BookPageView(this);
        bookPageView.setListener(new BookPageView.Listener() {
            @Override
            public void onPageChanged(int pageIndex, int totalPages) {
                if (bookPageLbl != null) bookPageLbl.setText((pageIndex + 1) + " / " + totalPages);
                if (currentDocId != null) {
                    prefs.edit().putInt("pg_" + currentDocId, pageIndex).putInt("ch_" + currentDocId, currentChapterIdx).apply();
                }
            }
            @Override
            public void onToggleHud() {
                boolean show = bookTopBar.getVisibility() != View.VISIBLE;
                bookTopBar.setVisibility(show ? View.VISIBLE : View.GONE);
                bookBotBar.setVisibility(show ? View.VISIBLE : View.GONE);
            }
        });
        bookView.addView(bookPageView, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Floating Top Bar
        bookTopBar = new LinearLayout(this);
        bookTopBar.setOrientation(LinearLayout.HORIZONTAL);
        bookTopBar.setGravity(Gravity.CENTER_VERTICAL);
        bookTopBar.setBackgroundColor(Color.argb(235, 20, 22, 28));
        bookTopBar.setPadding(dp(16), dp(12), dp(16), dp(12));

        Button back = makeBtn("← Библиотека", Color.parseColor("#2A2D38"), Color.WHITE);
        back.setOnClickListener(v -> showScreen(0));
        bookTopBar.addView(back);

        bookTitleTxt = new TextView(this);
        bookTitleTxt.setTextColor(Color.WHITE);
        bookTitleTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f);
        bookTitleTxt.setTypeface(Typeface.DEFAULT_BOLD);
        bookTitleTxt.setSingleLine(true);
        bookTitleTxt.setPadding(dp(14), 0, dp(14), 0);
        bookTopBar.addView(bookTitleTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button tocBtn = makeBtn("Оглавление", Color.parseColor("#2A2D38"), Color.WHITE);
        tocBtn.setOnClickListener(v -> showTocDialog());
        bookTopBar.addView(tocBtn);

        Button fm = makeBtn("A−", Color.parseColor("#2A2D38"), Color.WHITE);
        fm.setOnClickListener(v -> bookPageView.changeFontSize(-2f));
        bookTopBar.addView(fm);

        Button fp = makeBtn("A+", Color.parseColor("#2A2D38"), Color.WHITE);
        fp.setOnClickListener(v -> bookPageView.changeFontSize(2f));
        bookTopBar.addView(fp);

        Button themeBtn = makeBtn("Бумага", Color.parseColor("#2A2D38"), Color.WHITE);
        themeBtn.setOnClickListener(v -> themeBtn.setText(bookPageView.cycleTheme()));
        bookTopBar.addView(themeBtn);

        Button shotBtn = makeBtn("📷", Color.parseColor("#2A2D38"), Color.WHITE);
        shotBtn.setOnClickListener(v -> exportScreenshot(bookPageView.captureScreenshot()));
        bookTopBar.addView(shotBtn);

        bookTopBar.setVisibility(View.GONE);
        bookView.addView(bookTopBar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP));

        // Floating Bottom Bar (hidden until summoned)
        bookBotBar = new LinearLayout(this);
        bookBotBar.setOrientation(LinearLayout.HORIZONTAL);
        bookBotBar.setGravity(Gravity.CENTER_VERTICAL);
        bookBotBar.setBackgroundColor(Color.argb(235, 20, 22, 28));
        bookBotBar.setPadding(dp(20), dp(10), dp(20), dp(12));

        Button prevP = makeBtn("← Назад", Color.parseColor("#2A2D38"), Color.WHITE);
        prevP.setOnClickListener(v -> bookPageView.flipPage(-1));
        bookBotBar.addView(prevP);

        bookPageLbl = new TextView(this);
        bookPageLbl.setTextColor(Color.parseColor("#D1D5DB"));
        bookPageLbl.setGravity(Gravity.CENTER);
        bookPageLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        bookBotBar.addView(bookPageLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button nextP = makeBtn("Вперёд →", Color.parseColor("#2A2D38"), Color.WHITE);
        nextP.setOnClickListener(v -> bookPageView.flipPage(1));
        bookBotBar.addView(nextP);

        bookBotBar.setVisibility(View.GONE);
        bookView.addView(bookBotBar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM));
    }

    private void showTocDialog() {
        if (currentChapters == null || currentChapters.length() == 0) return;
        String[] titles = new String[currentChapters.length()];
        for (int i = 0; i < currentChapters.length(); i++) {
            JSONObject ch = currentChapters.optJSONObject(i);
            titles[i] = (i + 1) + ". " + (ch != null ? ch.optString("title", "Глава " + (i + 1)) : ("Глава " + (i + 1)));
        }
        new AlertDialog.Builder(this)
                .setTitle("Оглавление")
                .setItems(titles, (d, which) -> {
                    currentChapterIdx = which;
                    loadCurrentChapter(0);
                })
                .show();
    }

    private void loadCurrentChapter(int page) {
        if (currentChapters == null || currentChapterIdx < 0 || currentChapterIdx >= currentChapters.length()) return;
        JSONObject ch = currentChapters.optJSONObject(currentChapterIdx);
        bookPageView.setHtmlContent(ch != null ? ch.optString("html", "") : "", page);
    }

    // --- 3. FULLSCREEN PDF & PHOTO READER + ON-DEMAND EDIT MODE ---
    private void buildCanvasView() {
        canvasView = new FrameLayout(this);
        canvasView.setBackgroundColor(Color.parseColor("#111216"));

        annotateView = new AnnotateView(this);
        annotateView.setOnModifiedListener(this::saveCurrentOverlay);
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
                } else if ("image".equals(currentKind) && !imageDocs.isEmpty()) {
                    int n = imageIdx + dir;
                    return n >= 0 && n < imageDocs.size();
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
                else if ("image".equals(currentKind)) stepImage(dir);
            }
        });
        canvasView.addView(annotateView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // Reading Mode Top HUD (hidden by default until tapped)
        canvasTopPill = new LinearLayout(this);
        canvasTopPill.setOrientation(LinearLayout.HORIZONTAL);
        canvasTopPill.setGravity(Gravity.CENTER_VERTICAL);
        canvasTopPill.setBackground(pillBg(Color.argb(235, 24, 26, 32), 20, Color.argb(35, 255, 255, 255)));
        canvasTopPill.setPadding(dp(10), dp(6), dp(10), dp(6));
        canvasTopPill.setElevation(dp(8));

        Button back = makeBtn("← Библиотека", Color.parseColor("#2A2D38"), Color.WHITE);
        back.setOnClickListener(v -> { saveCurrentOverlay(); showScreen(0); });
        canvasTopPill.addView(back);

        canvasTitleTxt = new TextView(this);
        canvasTitleTxt.setTextColor(Color.WHITE);
        canvasTitleTxt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        canvasTitleTxt.setTypeface(Typeface.DEFAULT_BOLD);
        canvasTitleTxt.setSingleLine(true);
        canvasTitleTxt.setPadding(dp(10), 0, dp(10), 0);
        canvasTopPill.addView(canvasTitleTxt, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button editBtn = makeBtn("✏️ Редактировать", Color.parseColor("#007AFF"), Color.WHITE);
        LinearLayout.LayoutParams editLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        editLp.rightMargin = dp(6);
        editBtn.setLayoutParams(editLp);
        editBtn.setOnClickListener(v -> setCanvasEditMode(true));
        canvasTopPill.addView(editBtn);

        Button shotBtn = makeBtn("📷", Color.parseColor("#2A2D38"), Color.WHITE);
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        shotLp.rightMargin = dp(6);
        shotBtn.setLayoutParams(shotLp);
        shotBtn.setOnClickListener(v -> exportScreenshot(annotateView.captureScreenshot()));
        canvasTopPill.addView(shotBtn);

        Button saveReadBtn = makeBtn("💾", Color.parseColor("#2A2D38"), Color.WHITE);
        saveReadBtn.setOnClickListener(v -> showSaveDialog());
        canvasTopPill.addView(saveReadBtn);

        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        topLp.setMargins(dp(12), dp(12), dp(12), 0);
        canvasTopPill.setVisibility(View.GONE);
        canvasView.addView(canvasTopPill, topLp);

        // Reading Mode Bottom Page Bar (hidden by default until tapped)
        canvasReadBotPill = new LinearLayout(this);
        canvasReadBotPill.setOrientation(LinearLayout.HORIZONTAL);
        canvasReadBotPill.setGravity(Gravity.CENTER_VERTICAL);
        canvasReadBotPill.setBackground(pillBg(Color.argb(235, 24, 26, 32), 20, Color.argb(35, 255, 255, 255)));
        canvasReadBotPill.setPadding(dp(12), dp(6), dp(12), dp(6));
        canvasReadBotPill.setElevation(dp(8));

        Button pPrev = makeBtn("‹ Назад", Color.parseColor("#2A2D38"), Color.WHITE);
        pPrev.setOnClickListener(v -> annotateView.flipPageAnimated(-1));
        canvasReadBotPill.addView(pPrev);

        pdfPageLbl = new TextView(this);
        pdfPageLbl.setTextColor(Color.WHITE);
        pdfPageLbl.setGravity(Gravity.CENTER);
        pdfPageLbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        pdfPageLbl.setPadding(dp(14), 0, dp(14), 0);
        canvasReadBotPill.addView(pdfPageLbl, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button pNext = makeBtn("Вперёд ›", Color.parseColor("#2A2D38"), Color.WHITE);
        pNext.setOnClickListener(v -> annotateView.flipPageAnimated(1));
        canvasReadBotPill.addView(pNext);

        FrameLayout.LayoutParams readBotLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        readBotLp.setMargins(dp(24), 0, dp(24), dp(14));
        canvasReadBotPill.setVisibility(View.GONE);
        canvasView.addView(canvasReadBotPill, readBotLp);

        // Edit Mode Top Bar (shown ONLY in Edit Mode)
        canvasEditTopPill = new LinearLayout(this);
        canvasEditTopPill.setOrientation(LinearLayout.HORIZONTAL);
        canvasEditTopPill.setGravity(Gravity.CENTER_VERTICAL);
        canvasEditTopPill.setBackground(pillBg(Color.argb(238, 255, 255, 255), 22, Color.argb(35, 0, 0, 0)));
        canvasEditTopPill.setPadding(dp(10), dp(6), dp(10), dp(6));
        canvasEditTopPill.setElevation(dp(8));

        Button doneBtn = makeBtn("✓ Готово", Color.parseColor("#16A34A"), Color.WHITE);
        doneBtn.setOnClickListener(v -> {
            saveCurrentOverlay();
            setCanvasEditMode(false);
        });
        canvasEditTopPill.addView(doneBtn);

        View spacer = new View(this);
        canvasEditTopPill.addView(spacer, new LinearLayout.LayoutParams(0, 1, 1f));

        Button zm = makeBtn("−", Color.parseColor("#F2F2F7"), Color.parseColor("#1C1C1E"));
        zm.setOnClickListener(v -> annotateView.setZoom(annotateView.getZoom() - 0.25f));
        canvasEditTopPill.addView(zm);
        Button zp = makeBtn("+", Color.parseColor("#F2F2F7"), Color.parseColor("#1C1C1E"));
        zp.setOnClickListener(v -> annotateView.setZoom(annotateView.getZoom() + 0.25f));
        canvasEditTopPill.addView(zp);

        Button undoBtn = makeBtn("↩", Color.parseColor("#F2F2F7"), Color.parseColor("#1C1C1E"));
        undoBtn.setOnClickListener(v -> annotateView.undo());
        canvasEditTopPill.addView(undoBtn);
        Button redoBtn = makeBtn("↪", Color.parseColor("#F2F2F7"), Color.parseColor("#1C1C1E"));
        redoBtn.setOnClickListener(v -> annotateView.redo());
        canvasEditTopPill.addView(redoBtn);

        Button saveEditBtn = makeBtn("Сохранить", Color.parseColor("#007AFF"), Color.WHITE);
        saveEditBtn.setOnClickListener(v -> showSaveDialog());
        canvasEditTopPill.addView(saveEditBtn);

        FrameLayout.LayoutParams editTopLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP);
        editTopLp.setMargins(dp(12), dp(12), dp(12), 0);
        canvasEditTopPill.setVisibility(View.GONE);
        canvasView.addView(canvasEditTopPill, editTopLp);

        // Floating bottom Apple Markup dock (shown ONLY in Edit Mode)
        canvasBotDock = new HorizontalScrollView(this);
        canvasBotDock.setHorizontalScrollBarEnabled(false);
        canvasBotDock.setBackground(pillBg(Color.argb(238, 255, 255, 255), 24, Color.argb(35, 0, 0, 0)));
        canvasBotDock.setElevation(dp(10));

        LinearLayout tools = new LinearLayout(this);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        tools.setGravity(Gravity.CENTER_VERTICAL);
        tools.setPadding(dp(12), dp(8), dp(12), dp(8));

        Object[][] toolDefs = {
                {AnnotateView.TOOL_PAN, "✋ Рука"},
                {AnnotateView.TOOL_PEN, "🖋 Ручка"},
                {AnnotateView.TOOL_PENCIL, "✏️ Карандаш"},
                {AnnotateView.TOOL_HIGHLIGHT, "🖍 Маркер"},
                {AnnotateView.TOOL_TEXT, "T Текст"},
                {AnnotateView.TOOL_CHECK, "✓"},
                {AnnotateView.TOOL_CROSS, "✕"},
                {AnnotateView.TOOL_CIRCLE, "○"},
                {AnnotateView.TOOL_LINE, "━ Линия"},
                {AnnotateView.TOOL_RECT, "□ Рамка"},
                {AnnotateView.TOOL_ERASER, "Ластик"}
        };
        for (Object[] td : toolDefs) {
            int tId = (Integer) td[0];
            Button tb = makeBtn((String) td[1], Color.parseColor("#F2F2F7"), Color.parseColor("#1C1C1E"));
            tb.setTag(tId);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            tb.setLayoutParams(lp);
            tb.setOnClickListener(v -> selectTool(tId));
            toolButtons.add(tb);
            tools.addView(tb);
        }

        Button szBtn = makeBtn("Толщина: XS", Color.parseColor("#F2F2F7"), Color.parseColor("#1C1C1E"));
        LinearLayout.LayoutParams szLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        szLp.rightMargin = dp(8);
        szBtn.setLayoutParams(szLp);
        szBtn.setOnClickListener(v -> {
            sizeIdx = (sizeIdx + 1) % SIZES.length;
            annotateView.setStrokeWidth(SIZES[sizeIdx]);
            szBtn.setText("Толщина: " + SIZE_LABELS[sizeIdx]);
        });
        tools.addView(szBtn);

        int[] palette = {
                Color.parseColor("#1D4ED8"), Color.parseColor("#111827"),
                Color.parseColor("#DC2626"), Color.parseColor("#16A34A"),
                Color.parseColor("#7C3AED"), Color.parseColor("#FACC15"),
                Color.WHITE
        };
        for (int col : palette) {
            View sw = new View(this);
            sw.setBackground(pillBg(col, 14, Color.argb(90, 0, 0, 0)));
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(26), dp(26));
            slp.rightMargin = dp(6);
            sw.setLayoutParams(slp);
            sw.setOnClickListener(v -> {
                annotateView.setColor(col);
                Toast.makeText(this, "Цвет выбран", Toast.LENGTH_SHORT).show();
            });
            tools.addView(sw);
        }

        Button clrBtn = makeBtn("Очистить", Color.parseColor("#FEE2E2"), Color.parseColor("#B91C1C"));
        clrBtn.setOnClickListener(v -> annotateView.clearOverlay());
        tools.addView(clrBtn);

        canvasBotDock.setClipToOutline(true);
        canvasBotDock.addView(tools);
        canvasBotDock.setVisibility(View.GONE);

        FrameLayout.LayoutParams botLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        botLp.setMargins(dp(12), 0, dp(12), dp(12));
        canvasView.addView(canvasBotDock, botLp);

        selectTool(AnnotateView.TOOL_PEN);
    }

    private void setCanvasEditMode(boolean edit) {
        annotateView.setEditMode(edit);
        if (edit) canvasHudVisible = false;
        updateCanvasBars();
    }

    private void updateCanvasBars() {
        boolean edit = annotateView.isEditMode();
        canvasEditTopPill.setVisibility(edit ? View.VISIBLE : View.GONE);
        canvasBotDock.setVisibility(edit ? View.VISIBLE : View.GONE);
        canvasTopPill.setVisibility(!edit && canvasHudVisible ? View.VISIBLE : View.GONE);
        boolean multiPage = ("pdf".equals(currentKind) && pdfRenderer != null && pdfRenderer.getPageCount() > 1)
                || ("image".equals(currentKind) && imageDocs.size() > 1);
        canvasReadBotPill.setVisibility(!edit && canvasHudVisible && multiPage ? View.VISIBLE : View.GONE);
    }

    private void selectTool(int tId) {
        annotateView.setTool(tId);
        for (Button b : toolButtons) {
            boolean on = ((Integer) b.getTag()) == tId;
            b.setBackground(pillBg(on ? Color.parseColor("#007AFF") : Color.parseColor("#F2F2F7"), 14, 0));
            b.setTextColor(on ? Color.WHITE : Color.parseColor("#1C1C1E"));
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
        libraryView.setVisibility(idx == 0 ? View.VISIBLE : View.GONE);
        bookView.setVisibility(idx == 1 ? View.VISIBLE : View.GONE);
        canvasView.setVisibility(idx == 2 ? View.VISIBLE : View.GONE);
        applyFullscreen(idx != 0);
        if (idx == 1) {
            bookTopBar.setVisibility(View.GONE);
            bookBotBar.setVisibility(View.GONE);
        } else if (idx == 2) {
            canvasHudVisible = false;
            setCanvasEditMode(false);
        }
    }

    // --- File & Library Ops ---
    private File libDir() { File d = new File(getFilesDir(), "library"); if (!d.exists()) d.mkdirs(); return d; }
    private File overlayDir() { File d = new File(getFilesDir(), "overlays"); if (!d.exists()) d.mkdirs(); return d; }

    private static String fileKind(String name) {
        String l = name.toLowerCase();
        if (l.endsWith(".pdf")) return "pdf";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png") || l.endsWith(".webp") || l.endsWith(".bmp")) return "image";
        return "book";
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
                String display = sep >= 0 ? fn.substring(sep + 2) : fn;
                String kind = fileKind(display);
                if (!"all".equals(libFilter) && !libFilter.equals(kind)) continue;
                DocItem item = new DocItem();
                item.fileName = fn;
                item.name = display;
                item.kind = kind;
                item.sizeKb = Math.max(1, f.length() / 1024);
                visibleDocs.add(item);
            }
        }
        libAdapter.notifyDataSetChanged();
        emptyView.setVisibility(visibleDocs.isEmpty() ? View.VISIBLE : View.GONE);
        libList.setVisibility(visibleDocs.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void openDocItem(DocItem item) {
        File f = new File(libDir(), item.fileName);
        if (!f.exists()) return;
        f.setLastModified(System.currentTimeMillis());
        int sep = item.fileName.indexOf("__");
        currentFile = f;
        currentDocId = sep >= 0 ? item.fileName.substring(0, sep) : md5Short(item.fileName);
        currentName = item.name;
        currentKind = item.kind;

        if ("book".equals(item.kind)) {
            Toast.makeText(this, "Открываю книгу...", Toast.LENGTH_SHORT).show();
            new Thread(() -> {
                try {
                    JSONObject book = BookParser.parseBook(f, item.name);
                    runOnUiThread(() -> {
                        currentChapters = book.optJSONArray("chapters");
                        bookTitleTxt.setText(book.optString("title", item.name));
                        currentChapterIdx = prefs.getInt("ch_" + currentDocId, 0);
                        int savedPage = prefs.getInt("pg_" + currentDocId, 0);
                        if (currentChapters == null || currentChapterIdx >= currentChapters.length()) {
                            currentChapterIdx = 0; savedPage = 0;
                        }
                        showScreen(1);
                        loadCurrentChapter(savedPage);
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
                pdfPageIdx = Math.min(pdfRenderer.getPageCount() - 1, prefs.getInt("pdf_" + currentDocId, 0));
                canvasTitleTxt.setText(item.name);
                showScreen(2);
                renderCurrentPdfPage();
            } catch (Exception e) {
                Toast.makeText(this, "Ошибка PDF: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else {
            collectImageDocs(item.fileName);
            showScreen(2);
            renderCurrentImage();
        }
    }

    private void collectImageDocs(String activeFileName) {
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
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        int sample = 1;
        while (opts.outWidth / sample > maxDim || opts.outHeight / sample > maxDim) sample *= 2;
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = sample;
        return BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
    }

    private void renderCurrentImage() {
        if (imageDocs.isEmpty() || imageIdx < 0 || imageIdx >= imageDocs.size()) return;
        DocItem item = imageDocs.get(imageIdx);
        File f = new File(libDir(), item.fileName);
        int sep = item.fileName.indexOf("__");
        currentFile = f;
        currentDocId = sep >= 0 ? item.fileName.substring(0, sep) : md5Short(item.fileName);
        currentName = item.name;
        currentKind = "image";
        canvasTitleTxt.setText(item.name);
        pdfPageLbl.setText((imageIdx + 1) + " / " + imageDocs.size());
        Bitmap bg = decodeSampledBitmap(f, 2048);
        File ovFile = new File(overlayDir(), currentDocId + "_img.png");
        Bitmap ov = ovFile.exists() ? BitmapFactory.decodeFile(ovFile.getAbsolutePath()) : null;
        annotateView.setPageBitmaps(bg, ov);
    }

    private Bitmap renderAdjacentComposite(int dir) {
        try {
            if ("pdf".equals(currentKind) && pdfRenderer != null) {
                int target = pdfPageIdx + dir;
                if (target < 0 || target >= pdfRenderer.getPageCount()) return null;
                PdfRenderer.Page page = pdfRenderer.openPage(target);
                float scale = Math.min(1.6f, 1280f / Math.max(1, page.getWidth()));
                int w = Math.max(1, Math.round(page.getWidth() * scale));
                int h = Math.max(1, Math.round(page.getHeight() * scale));
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(Color.WHITE);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();
                File ovFile = new File(overlayDir(), currentDocId + "_p" + target + ".png");
                if (ovFile.exists()) {
                    Bitmap ov = BitmapFactory.decodeFile(ovFile.getAbsolutePath());
                    if (ov != null) {
                        new Canvas(bmp).drawBitmap(ov, null, new Rect(0, 0, w, h), new Paint(Paint.FILTER_BITMAP_FLAG));
                        ov.recycle();
                    }
                }
                return bmp;
            } else if ("image".equals(currentKind) && !imageDocs.isEmpty()) {
                int target = imageIdx + dir;
                if (target < 0 || target >= imageDocs.size()) return null;
                DocItem di = imageDocs.get(target);
                File f = new File(libDir(), di.fileName);
                Bitmap bg = decodeSampledBitmap(f, 1280);
                if (bg == null) return null;
                Bitmap out = bg.copy(Bitmap.Config.ARGB_8888, true);
                bg.recycle();
                int sep = di.fileName.indexOf("__");
                String docId = sep >= 0 ? di.fileName.substring(0, sep) : md5Short(di.fileName);
                File ovFile = new File(overlayDir(), docId + "_img.png");
                if (ovFile.exists()) {
                    Bitmap ov = BitmapFactory.decodeFile(ovFile.getAbsolutePath());
                    if (ov != null) {
                        new Canvas(out).drawBitmap(ov, null, new Rect(0, 0, out.getWidth(), out.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
                        ov.recycle();
                    }
                }
                return out;
            }
        } catch (Exception ignored) {}
        return null;
    }

    private void renderCurrentPdfPage() {
        if (pdfRenderer == null) return;
        prefs.edit().putInt("pdf_" + currentDocId, pdfPageIdx).apply();
        pdfPageLbl.setText((pdfPageIdx + 1) + " / " + pdfRenderer.getPageCount());
        PdfRenderer.Page page = pdfRenderer.openPage(pdfPageIdx);
        float scale = Math.min(2.0f, 1600f / Math.max(1, page.getWidth()));
        int w = Math.max(1, Math.round(page.getWidth() * scale));
        int h = Math.max(1, Math.round(page.getHeight() * scale));
        Bitmap bg = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        bg.eraseColor(Color.WHITE);
        page.render(bg, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
        page.close();

        File ovFile = new File(overlayDir(), currentDocId + "_p" + pdfPageIdx + ".png");
        Bitmap ov = ovFile.exists() ? BitmapFactory.decodeFile(ovFile.getAbsolutePath()) : null;
        annotateView.setPageBitmaps(bg, ov);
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

    private void showSaveDialog() {
        List<String> items = new ArrayList<>();
        items.add("Сохранить пометки (отдельно для этого файла)");
        if ("pdf".equals(currentKind)) items.add("Пересохранить в PDF (с пометками)");
        else if ("image".equals(currentKind)) items.add("Сохранить фото с пометками (PNG)");
        items.add("Скриншот текущей страницы (PNG)");

        new AlertDialog.Builder(this)
                .setTitle("Сохранение")
                .setItems(items.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        saveCurrentOverlay();
                        Toast.makeText(this, "Пометки сохранены отдельно!", Toast.LENGTH_SHORT).show();
                    } else if (which == 1) {
                        exportCurrentDoc();
                    } else {
                        exportScreenshot(annotateView.captureScreenshot());
                    }
                })
                .show();
    }

    private void exportScreenshot(Bitmap bmp) {
        if (bmp == null) return;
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
            }
        }).start();
    }

    private void saveCurrentOverlay() {
        if (currentDocId == null || annotateView == null || annotateView.getOverlayBitmap() == null) return;
        String key = "pdf".equals(currentKind) ? ("p" + pdfPageIdx) : "img";
        File ov = new File(overlayDir(), currentDocId + "_" + key + ".png");
        try (FileOutputStream fos = new FileOutputStream(ov)) {
            annotateView.getOverlayBitmap().compress(Bitmap.CompressFormat.PNG, 95, fos);
        } catch (Exception ignored) {}
    }

    private void exportCurrentDoc() {
        saveCurrentOverlay();
        Toast.makeText(this, "Подготавливаю файл...", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            try {
                if ("pdf".equals(currentKind) && pdfRenderer != null) {
                    PdfDocument outDoc = new PdfDocument();
                    int count = pdfRenderer.getPageCount();
                    for (int i = 0; i < count; i++) {
                        PdfRenderer.Page page = pdfRenderer.openPage(i);
                        int pw = page.getWidth(), ph = page.getHeight();
                        float scale = Math.min(2.0f, 1600f / Math.max(1, pw));
                        Bitmap pb = Bitmap.createBitmap(Math.round(pw * scale), Math.round(ph * scale), Bitmap.Config.ARGB_8888);
                        pb.eraseColor(Color.WHITE);
                        page.render(pb, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                        page.close();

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
            }
        }).start();
    }

    private void importAndOpenUri(Uri uri) {
        new Thread(() -> {
            try {
                String name = queryDisplayName(uri);
                String safeName = name.replaceAll("[^a-zA-Z0-9а-яА-ЯёЁ._ -]", "_");
                String docId = md5Short(uri.toString() + ":" + safeName);
                File dest = new File(libDir(), docId + "__" + safeName);
                try (InputStream is = getContentResolver().openInputStream(uri);
                     FileOutputStream fos = new FileOutputStream(dest)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
                }
                runOnUiThread(() -> {
                    refreshLibrary();
                    for (DocItem it : visibleDocs) {
                        if (it.fileName.equals(dest.getName())) { openDocItem(it); break; }
                    }
                });
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Ошибка открытия: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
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

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_OPEN_FILE) {
            importAndOpenUri(uri);
        } else if ((requestCode == REQ_SAVE_PDF || requestCode == REQ_SAVE_IMAGE) && pendingExportFile != null) {
            File src = pendingExportFile;
            pendingExportFile = null;
            new Thread(() -> {
                try (InputStream is = new FileInputStream(src);
                     OutputStream os = getContentResolver().openOutputStream(uri)) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
                    os.flush();
                    runOnUiThread(() -> Toast.makeText(this, "Файл сохранён!", Toast.LENGTH_SHORT).show());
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
            if (canvasView.getVisibility() == View.VISIBLE) saveCurrentOverlay();
            showScreen(0);
            refreshLibrary();
            return;
        }
        super.onBackPressed();
    }

    private void closePdf() {
        try { if (pdfRenderer != null) pdfRenderer.close(); } catch (Exception ignored) {}
        try { if (pdfPfd != null) pdfPfd.close(); } catch (Exception ignored) {}
        pdfRenderer = null;
        pdfPfd = null;
    }

    @Override
    protected void onDestroy() {
        closePdf();
        super.onDestroy();
    }
}
