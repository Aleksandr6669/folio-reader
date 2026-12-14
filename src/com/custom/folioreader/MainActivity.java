package com.custom.folioreader;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.pdf.PdfDocument;
import android.graphics.pdf.PdfRenderer;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Comparator;

public class MainActivity extends Activity {
    private static final int REQ_OPEN_FILE = 1001;
    private static final int REQ_SAVE_PDF = 1002;
    private static final int REQ_SAVE_IMAGE = 1003;

    private WebView webView;
    private File currentFile;
    private String currentDocId;
    private String currentName;
    private ParcelFileDescriptor pdfPfd;
    private PdfRenderer pdfRenderer;
    private File pendingExportFile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#0e1117"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(true);
        ws.setAllowFileAccessFromFileURLs(true);
        ws.setAllowUniversalAccessFromFileURLs(true);
        webView.addJavascriptInterface(new ReaderBridge(), "Android");
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageFinished(WebView view, String url) {
                handleIncomingIntent(getIntent());
            }
        });
        webView.setWebChromeClient(new WebChromeClient());
        setContentView(webView);
        webView.loadUrl("file:///android_asset/index.html");
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIncomingIntent(intent);
    }

    private void handleIncomingIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            importAndOpenUri(intent.getData());
            intent.setAction(null);
        }
    }

    private File libDir() {
        File d = new File(getFilesDir(), "library");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    private File overlayDir() {
        File d = new File(getFilesDir(), "overlays");
        if (!d.exists()) d.mkdirs();
        return d;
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
        } catch (Exception e) {
            return String.valueOf(Math.abs(s.hashCode()));
        }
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
                runOnUiThread(() -> webView.evaluateJavascript(
                        "window.onFileImported && window.onFileImported(" + JSONObject.quote(dest.getName()) + ")", null));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(this, "Ошибка открытия: " + e.getMessage(), Toast.LENGTH_LONG).show());
            }
        }).start();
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
                    runOnUiThread(() -> {
                        Toast.makeText(this, "Файл успешно сохранён!", Toast.LENGTH_SHORT).show();
                        webView.evaluateJavascript("window.onExportDone && window.onExportDone(true)", null);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> Toast.makeText(this, "Ошибка сохранения: " + e.getMessage(), Toast.LENGTH_LONG).show());
                }
            }).start();
        }
    }

    private static String fileKind(String name) {
        String l = name.toLowerCase();
        if (l.endsWith(".pdf")) return "pdf";
        if (l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".png") || l.endsWith(".webp") || l.endsWith(".bmp")) return "image";
        return "book";
    }

    private class ReaderBridge {

        @JavascriptInterface
        public void pickFile() {
            runOnUiThread(() -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                startActivityForResult(i, REQ_OPEN_FILE);
            });
        }

        @JavascriptInterface
        public String listLibrary() {
            try {
                File[] files = libDir().listFiles();
                if (files == null) return "[]";
                Arrays.sort(files, Comparator.comparingLong(File::lastModified).reversed());
                JSONArray arr = new JSONArray();
                for (File f : files) {
                    if (!f.isFile()) continue;
                    String fn = f.getName();
                    int sep = fn.indexOf("__");
                    String display = sep >= 0 ? fn.substring(sep + 2) : fn;
                    JSONObject o = new JSONObject();
                    o.put("fileName", fn);
                    o.put("name", display);
                    o.put("kind", fileKind(display));
                    o.put("sizeKb", Math.max(1, f.length() / 1024));
                    arr.put(o);
                }
                return arr.toString();
            } catch (Exception e) {
                return "[]";
            }
        }

        @JavascriptInterface
        public void deleteFromLibrary(String fileName) {
            File f = new File(libDir(), fileName);
            if (f.exists()) f.delete();
        }

        @JavascriptInterface
        public String openLibraryFile(String fileName) {
            try {
                File f = new File(libDir(), fileName);
                if (!f.exists()) return "{\"ok\":false,\"error\":\"Файл не найден\"}";
                int sep = fileName.indexOf("__");
                String display = sep >= 0 ? fileName.substring(sep + 2) : fileName;
                String docId = sep >= 0 ? fileName.substring(0, sep) : md5Short(fileName);
                currentFile = f;
                currentDocId = docId;
                currentName = display;
                f.setLastModified(System.currentTimeMillis());

                String kind = fileKind(display);
                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("kind", kind);
                res.put("docId", docId);
                res.put("name", display);

                if ("pdf".equals(kind)) {
                    closePdf();
                    pdfPfd = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
                    pdfRenderer = new PdfRenderer(pdfPfd);
                    res.put("pageCount", pdfRenderer.getPageCount());
                } else if ("image".equals(kind)) {
                    BitmapFactory.Options opts = new BitmapFactory.Options();
                    opts.inJustDecodeBounds = true;
                    BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
                    int sample = 1;
                    while (opts.outWidth / sample > 2048 || opts.outHeight / sample > 2048) sample *= 2;
                    opts.inJustDecodeBounds = false;
                    opts.inSampleSize = sample;
                    Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
                    ByteArrayOutputStream bos = new ByteArrayOutputStream();
                    bmp.compress(Bitmap.CompressFormat.JPEG, 92, bos);
                    res.put("width", bmp.getWidth());
                    res.put("height", bmp.getHeight());
                    res.put("dataUrl", "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP));
                    File ov = new File(overlayDir(), docId + "_img.png");
                    if (ov.exists()) {
                        byte[] ovBytes = readBytes(ov);
                        res.put("overlayUrl", "data:image/png;base64," + Base64.encodeToString(ovBytes, Base64.NO_WRAP));
                    }
                } else {
                    JSONObject book = BookParser.parseBook(f, display);
                    res.put("book", book);
                }
                return res.toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}";
            }
        }

        @JavascriptInterface
        public String renderPdfPage(int pageIndex) {
            try {
                if (pdfRenderer == null || pageIndex < 0 || pageIndex >= pdfRenderer.getPageCount()) {
                    return "{\"ok\":false}";
                }
                PdfRenderer.Page page = pdfRenderer.openPage(pageIndex);
                float scale = Math.min(2.0f, 1600f / Math.max(1, page.getWidth()));
                int w = Math.max(1, Math.round(page.getWidth() * scale));
                int h = Math.max(1, Math.round(page.getHeight() * scale));
                Bitmap bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                bmp.eraseColor(Color.WHITE);
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                page.close();

                ByteArrayOutputStream bos = new ByteArrayOutputStream();
                bmp.compress(Bitmap.CompressFormat.JPEG, 88, bos);
                bmp.recycle();

                JSONObject res = new JSONObject();
                res.put("ok", true);
                res.put("width", w);
                res.put("height", h);
                res.put("dataUrl", "data:image/jpeg;base64," + Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP));

                File ov = new File(overlayDir(), currentDocId + "_p" + pageIndex + ".png");
                if (ov.exists()) {
                    byte[] ovBytes = readBytes(ov);
                    res.put("overlayUrl", "data:image/png;base64," + Base64.encodeToString(ovBytes, Base64.NO_WRAP));
                }
                return res.toString();
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}";
            }
        }

        @JavascriptInterface
        public void saveOverlay(String key, String pngDataUrl) {
            try {
                if (currentDocId == null) return;
                File ov = new File(overlayDir(), currentDocId + "_" + key + ".png");
                if (pngDataUrl == null || !pngDataUrl.contains(",")) {
                    if (ov.exists()) ov.delete();
                    return;
                }
                byte[] bytes = Base64.decode(pngDataUrl.substring(pngDataUrl.indexOf(',') + 1), Base64.DEFAULT);
                try (FileOutputStream fos = new FileOutputStream(ov)) {
                    fos.write(bytes);
                }
            } catch (Exception ignored) {}
        }

        @JavascriptInterface
        public String exportAnnotatedPdf() {
            try {
                if (pdfRenderer == null || currentFile == null) return "{\"ok\":false,\"error\":\"Нет открытого PDF\"}";
                PdfDocument outDoc = new PdfDocument();
                int count = pdfRenderer.getPageCount();
                for (int i = 0; i < count; i++) {
                    PdfRenderer.Page page = pdfRenderer.openPage(i);
                    int pw = page.getWidth();
                    int ph = page.getHeight();
                    float scale = Math.min(2.0f, 1600f / Math.max(1, pw));
                    int bw = Math.max(1, Math.round(pw * scale));
                    int bh = Math.max(1, Math.round(ph * scale));
                    Bitmap pageBmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888);
                    pageBmp.eraseColor(Color.WHITE);
                    page.render(pageBmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT);
                    page.close();

                    PdfDocument.PageInfo pi = new PdfDocument.PageInfo.Builder(pw, ph, i + 1).create();
                    PdfDocument.Page outPage = outDoc.startPage(pi);
                    Canvas c = outPage.getCanvas();
                    c.drawBitmap(pageBmp, null, new Rect(0, 0, pw, ph), new Paint(Paint.FILTER_BITMAP_FLAG));
                    pageBmp.recycle();

                    File ov = new File(overlayDir(), currentDocId + "_p" + i + ".png");
                    if (ov.exists()) {
                        Bitmap ovBmp = BitmapFactory.decodeFile(ov.getAbsolutePath());
                        if (ovBmp != null) {
                            c.drawBitmap(ovBmp, null, new Rect(0, 0, pw, ph), new Paint(Paint.FILTER_BITMAP_FLAG));
                            ovBmp.recycle();
                        }
                    }
                    outDoc.finishPage(outPage);
                }

                File tmp = new File(getCacheDir(), "export.pdf");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    outDoc.writeTo(fos);
                }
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
                return "{\"ok\":true}";
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}";
            }
        }

        @JavascriptInterface
        public String exportAnnotatedImage(String overlayPngDataUrl) {
            try {
                if (currentFile == null) return "{\"ok\":false,\"error\":\"Нет открытого изображения\"}";
                Bitmap orig = BitmapFactory.decodeFile(currentFile.getAbsolutePath());
                if (orig == null) return "{\"ok\":false,\"error\":\"Не удалось прочитать изображение\"}";
                Bitmap merged = orig.copy(Bitmap.Config.ARGB_8888, true);
                orig.recycle();
                Canvas c = new Canvas(merged);
                if (overlayPngDataUrl != null && overlayPngDataUrl.contains(",")) {
                    byte[] bytes = Base64.decode(overlayPngDataUrl.substring(overlayPngDataUrl.indexOf(',') + 1), Base64.DEFAULT);
                    Bitmap ov = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
                    if (ov != null) {
                        c.drawBitmap(ov, null, new Rect(0, 0, merged.getWidth(), merged.getHeight()), new Paint(Paint.FILTER_BITMAP_FLAG));
                        ov.recycle();
                    }
                }
                File tmp = new File(getCacheDir(), "export.png");
                try (FileOutputStream fos = new FileOutputStream(tmp)) {
                    merged.compress(Bitmap.CompressFormat.PNG, 95, fos);
                }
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
                return "{\"ok\":true}";
            } catch (Exception e) {
                return "{\"ok\":false,\"error\":" + JSONObject.quote(String.valueOf(e.getMessage())) + "}";
            }
        }
    }

    private static byte[] readBytes(File f) throws Exception {
        try (FileInputStream fis = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }
}
