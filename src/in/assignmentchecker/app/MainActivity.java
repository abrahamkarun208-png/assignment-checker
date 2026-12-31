package in.assignmentchecker.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.ProgressDialog;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.content.pm.SigningInfo;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.Base64;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Assignment Checker Android app.
 *
 * Hosts the bundled web app (assets/index.html + vendored pdf.js/jsPDF/
 * fonts) in a full-screen WebView, served from the synthetic origin
 * https://assignmentchecker.local/ via shouldInterceptRequest. A real
 * https origin (instead of file://) makes IndexedDB, localStorage and
 * the pdf.js Web Worker behave like in Chrome, fully offline.
 *
 * All web storage lives in app-private storage, so closing/exiting the
 * app and reopening it resumes drafts. Data is lost only if the app is
 * uninstalled or its storage is cleared in Android Settings; updates
 * must be installed over the existing app.
 *
 * JS bridge contract (window.AndroidBridge) is documented in README.md.
 * The bundled page adapts its AssignmentCheckerNative save/share hook
 * onto this bridge's chunked transfer.
 */
public class MainActivity extends Activity {

    private static final int REQ_FILE_CHOOSER = 1001;
    private static final int REQ_LINK_FOLDER = 1002;
    private static final String LOCAL_HOST = "assignmentchecker.local";
    private static final String START_URL = "https://" + LOCAL_HOST + "/index.html";
    private static final String UPDATE_API =
            "https://api.github.com/repos/abrahamkarun208-png/assignment-checker/releases/latest";
    private static final long UPDATE_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000;
    /** "Later" snoozes the prompt for this version for a day. */
    private static final long UPDATE_SNOOZE_MS = 24L * 60 * 60 * 1000;

    private WebView webView;
    private ValueCallback<Uri[]> filePathCallback;
    private boolean updateCheckRunning = false;
    private boolean pageLoaded = false;
    /** Queued email-attachment imports, oldest first. Guarded by itself. */
    private final List<PendingImport> pendingImports = new ArrayList<PendingImport>();
    /** Raw bytes per import chunk; base64 form is exactly 512 KB. */
    private static final int IMPORT_CHUNK_BYTES = 384 * 1024;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(webView);

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // localStorage
        s.setDatabaseEnabled(true);            // IndexedDB
        s.setAllowFileAccess(false);           // assets served via intercept
        s.setAllowContentAccess(true);         // content:// from file picker
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        // The web app implements its own page zoom; native zoom controls off.
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView view,
                                                              WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (LOCAL_HOST.equals(uri.getHost())) {
                    return serveAsset(uri.getPath());
                }
                return null; // verse APIs etc. go to the network
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                // If an email attachment arrived before the page was
                // ready, tell the page to poll getPendingImport() now.
                // (The page also polls once on init; its busy/duplicate
                // guards make a double signal harmless.)
                dispatchNativeImportEvent();
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (url.startsWith("https://" + LOCAL_HOST + "/")
                        || url.startsWith("about:")
                        || url.startsWith("data:")
                        || url.startsWith("blob:")) {
                    return false;
                }
                // External links (help/attribution pages) open in the browser.
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (Exception ignored) {
                }
                return true;
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view,
                                             ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = params.createIntent();
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                if (params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE) {
                    intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                }
                try {
                    startActivityForResult(intent, REQ_FILE_CHOOSER);
                } catch (Exception e) {
                    filePathCallback = null;
                    callback.onReceiveValue(null);
                    toast("No file picker available");
                    return false;
                }
                return true;
            }
        });

        // Fallback for plain <a download> / blob: exports that do not use
        // the bridge: fetch the blob in-page and hand base64 to the bridge.
        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent,
                                        String contentDisposition, String mimeType,
                                        long contentLength) {
                String fileName = URLUtil.guessFileName(url, contentDisposition, mimeType);
                if (url.startsWith("blob:") || url.startsWith("data:")) {
                    String js = "(function(){"
                            + "fetch(" + jsString(url) + ").then(function(r){return r.blob();})"
                            + ".then(function(b){var fr=new FileReader();"
                            + "fr.onload=function(){AndroidBridge.saveBase64File("
                            + jsString(fileName) + "," + jsString(mimeType == null ? "application/octet-stream" : mimeType)
                            + ",fr.result);};fr.readAsDataURL(b);})"
                            + ".catch(function(e){AndroidBridge.reportError('Download failed: '+e);});"
                            + "})();";
                    webView.evaluateJavascript(js, null);
                } else {
                    try {
                        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                    } catch (Exception ignored) {
                        toast("Cannot open download link");
                    }
                }
            }
        });

        if (savedInstanceState != null) {
            webView.restoreState(savedInstanceState);
        }
        if (webView.getUrl() == null) {
            webView.loadUrl(START_URL);
        }

        // Restore any import copied earlier but not yet consumed by the
        // page (e.g. app was killed), then handle a cold-start email
        // attachment intent (ACTION_VIEW/SEND/SEND_MULTIPLE).
        restorePendingImports();
        handleImportIntent(getIntent());

        // Quiet update check at most once a day; manual check is in the
        // page footer ("Check for app updates").
        maybeCheckForUpdates(false);
    }

    /** Serve a bundled asset for https://assignmentchecker.local/<path>. */
    private WebResourceResponse serveAsset(String path) {
        String assetPath = (path == null || path.equals("/")) ? "index.html"
                : path.startsWith("/") ? path.substring(1) : path;
        if (assetPath.contains("..")) {
            return new WebResourceResponse("text/plain", "UTF-8",
                    new java.io.ByteArrayInputStream(new byte[0]));
        }
        try {
            InputStream in = getAssets().open(assetPath);
            String mime = mimeFor(assetPath);
            String encoding = (mime.startsWith("text/") || mime.contains("javascript")
                    || mime.contains("json") || mime.contains("css")) ? "UTF-8" : null;
            return new WebResourceResponse(mime, encoding, in);
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "UTF-8",
                    new java.io.ByteArrayInputStream(new byte[0]));
        }
    }

    private static String mimeFor(String path) {
        String p = path.toLowerCase();
        if (p.endsWith(".html")) return "text/html";
        if (p.endsWith(".js")) return "text/javascript";
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".woff2")) return "font/woff2";
        if (p.endsWith(".woff")) return "font/woff";
        if (p.endsWith(".json")) return "application/json";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".txt")) return "text/plain";
        return "application/octet-stream";
    }

    @Override
    protected void onPause() {
        // Flush web storage so drafts/comments survive exit; the web app
        // also autosaves on every change and on visibilitychange/pagehide.
        try {
            CookieManager.getInstance().flush();
        } catch (Exception ignored) {
        }
        if (webView != null) webView.onPause();
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) webView.onResume();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        // App already running (singleTop): a new email attachment
        // arrives here; copy it and notify the loaded page.
        handleImportIntent(intent);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) webView.saveState(outState);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_FILE_CHOOSER && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
        if (requestCode == REQ_LINK_FOLDER) {
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                Uri treeUri = data.getData();
                try {
                    getContentResolver().takePersistableUriPermission(treeUri,
                            Intent.FLAG_GRANT_READ_URI_PERMISSION);
                } catch (Exception ignored) {
                }
                String name = queryTreeName(treeUri);
                getSharedPreferences("linkedfolder", MODE_PRIVATE).edit()
                        .putString("uri", treeUri.toString())
                        .putString("name", name).apply();
                toast("Linked folder: " + name);
            }
            dispatchLinkedFolderChanged();
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private void toast(final String msg) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, msg, Toast.LENGTH_LONG).show();
            }
        });
    }

    private static String jsString(String value) {
        if (value == null) return "''";
        return "'" + value.replace("\\", "\\\\").replace("'", "\\'")
                .replace("\n", "\\n").replace("\r", "\\r") + "'";
    }

    private static String sanitizeFileName(String name) {
        if (name == null || name.trim().isEmpty()) return "assignment-checker-export.pdf";
        String clean = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").trim();
        if (clean.isEmpty() || clean.equals(".") || clean.equals("..")) {
            return "assignment-checker-export.pdf";
        }
        if (clean.length() > 120) clean = clean.substring(0, 120);
        return clean;
    }

    private static byte[] decodeBase64(String data) {
        String b64 = data;
        int comma = b64.indexOf(',');
        if (b64.startsWith("data:") && comma >= 0) b64 = b64.substring(comma + 1);
        return Base64.decode(b64, Base64.DEFAULT);
    }

    private static String jsonResult(boolean ok, String detail) {
        String safe = detail == null ? "" : detail.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"ok\":" + ok + ",\"detail\":\"" + safe + "\"}";
    }

    private String appVersion() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "0";
        }
    }

    /** Write bytes to Download/AssignmentChecker (MediaStore on API 29+). */
    private String saveToDownloads(String fileName, String mimeType, File source) throws IOException {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentResolver resolver = getContentResolver();
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            values.put(MediaStore.Downloads.MIME_TYPE, mimeType);
            values.put(MediaStore.Downloads.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/AssignmentChecker");
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IOException("MediaStore insert failed");
            OutputStream out = resolver.openOutputStream(uri);
            if (out == null) throw new IOException("Cannot open Downloads file");
            copyFile(source, out);
            out.close();
            values.clear();
            values.put(MediaStore.Downloads.IS_PENDING, 0);
            resolver.update(uri, values, null, null);
            return "Download/AssignmentChecker/" + fileName;
        }
        File dir = new File(getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS), "AssignmentChecker");
        if (!dir.exists()) dir.mkdirs();
        File dest = new File(dir, fileName);
        OutputStream out = new FileOutputStream(dest);
        copyFile(source, out);
        out.close();
        return dest.getAbsolutePath();
    }

    private static void copyFile(File source, OutputStream out) throws IOException {
        java.io.FileInputStream in = new java.io.FileInputStream(source);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        out.flush();
    }

    private void shareFile(File file, String mimeType, String title) {
        Uri uri = ShareFileProvider.uriForFile(file);
        Intent intent = new Intent(Intent.ACTION_SEND);
        intent.setType(mimeType);
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        if (title != null && !title.isEmpty()) intent.putExtra(Intent.EXTRA_SUBJECT, title);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        final Intent chooser = Intent.createChooser(intent, "Share corrected PDF");
        chooser.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                startActivity(chooser);
            }
        });
    }

    /* ---------------- in-app update check (GitHub Releases) ---------------- */

    private synchronized void maybeCheckForUpdates(final boolean manual) {
        if (updateCheckRunning) return;
        final SharedPreferences prefs = getSharedPreferences("updates", MODE_PRIVATE);
        long now = System.currentTimeMillis();
        if (!manual && now - prefs.getLong("last_check", 0) < UPDATE_CHECK_INTERVAL_MS) {
            return;
        }
        updateCheckRunning = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    prefs.edit().putLong("last_check", System.currentTimeMillis()).apply();
                    HttpURLConnection conn = (HttpURLConnection) new URL(UPDATE_API).openConnection();
                    conn.setConnectTimeout(10000);
                    conn.setReadTimeout(15000);
                    conn.setRequestProperty("Accept", "application/vnd.github+json");
                    conn.setRequestProperty("User-Agent", "AssignmentChecker-Android");
                    if (conn.getResponseCode() != 200) {
                        if (manual) toast("Update check failed. Try again later.");
                        return;
                    }
                    StringBuilder sb = new StringBuilder();
                    BufferedReader reader = new BufferedReader(
                            new InputStreamReader(conn.getInputStream(), "UTF-8"));
                    String line;
                    while ((line = reader.readLine()) != null) sb.append(line);
                    reader.close();
                    JSONObject release = new JSONObject(sb.toString());
                    String tag = release.optString("tag_name", "");
                    String latest = tag.startsWith("v") ? tag.substring(1) : tag;
                    String apkUrl = null;
                    long apkSize = 0;
                    JSONArray assets = release.optJSONArray("assets");
                    if (assets != null) {
                        for (int i = 0; i < assets.length(); i++) {
                            JSONObject asset = assets.optJSONObject(i);
                            if (asset != null
                                    && asset.optString("name", "").toLowerCase().endsWith(".apk")) {
                                apkUrl = asset.optString("browser_download_url", null);
                                apkSize = asset.optLong("size", 0);
                                break;
                            }
                        }
                    }
                    if (latest.isEmpty() || apkUrl == null) {
                        if (manual) toast("No update found.");
                        return;
                    }
                    if (compareVersions(latest, appVersion()) > 0) {
                        // Respect a recent "Later" for this version on
                        // automatic checks; manual check always prompts.
                        if (!manual
                                && latest.equals(prefs.getString("snoozed_version", ""))
                                && System.currentTimeMillis()
                                        < prefs.getLong("snooze_until", 0)) {
                            return;
                        }
                        promptUpdate(latest, apkUrl, apkSize);
                    } else if (manual) {
                        toast("You have the latest version (" + appVersion() + ").");
                    }
                } catch (Exception e) {
                    // Offline / no release yet: stay silent unless manual.
                    if (manual) toast("Update check failed. Check internet and try again.");
                } finally {
                    synchronized (MainActivity.this) {
                        updateCheckRunning = false;
                    }
                }
            }
        }).start();
    }

    private static int compareVersions(String a, String b) {
        String[] pa = a.split("\\.");
        String[] pb = b.split("\\.");
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? parseIntSafe(pa[i]) : 0;
            int vb = i < pb.length ? parseIntSafe(pb[i]) : 0;
            if (va != vb) return va < vb ? -1 : 1;
        }
        return 0;
    }

    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.replaceAll("[^0-9].*$", ""));
        } catch (Exception e) {
            return 0;
        }
    }

    private void promptUpdate(final String latest, final String apkUrl,
                              final long apkSize) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                new AlertDialog.Builder(MainActivity.this)
                        .setTitle("Update available: v" + latest
                                + " \u00b7 \u0d2a\u0d41\u0d24\u0d3f\u0d2f "
                                + "\u0d05\u0d2a\u0d4d\u0d21\u0d47\u0d31\u0d4d\u0d31\u0d4d")
                        .setMessage("A new Assignment Checker version is ready. "
                                + "Updating keeps all saved assignments, comments and drafts. "
                                + "Install it over the current app - do not uninstall first.\n\n"
                                + "\u0d38\u0d47\u0d35\u0d4d \u0d1a\u0d46\u0d2f\u0d4d\u0d24 "
                                + "\u0d05\u0d38\u0d48\u0d7b\u0d2e\u0d46\u0d28\u0d4d\u0d31\u0d41\u0d15\u0d33\u0d41\u0d02 "
                                + "\u0d15\u0d2e\u0d28\u0d4d\u0d31\u0d41\u0d15\u0d33\u0d41\u0d02 "
                                + "\u0d28\u0d3f\u0d32\u0d28\u0d3f\u0d7d\u0d15\u0d4d\u0d15\u0d41\u0d02.")
                        .setPositiveButton("Update now \u00b7 \u0d07\u0d2a\u0d4d\u0d2a\u0d4b\u0d7e",
                                new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                downloadAndInstall(apkUrl, latest, apkSize);
                            }
                        })
                        .setNegativeButton("Later \u00b7 \u0d2a\u0d3f\u0d28\u0d4d\u0d28\u0d40\u0d1f\u0d4d",
                                new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface dialog, int which) {
                                getSharedPreferences("updates", MODE_PRIVATE).edit()
                                        .putString("snoozed_version", latest)
                                        .putLong("snooze_until",
                                                System.currentTimeMillis() + UPDATE_SNOOZE_MS)
                                        .apply();
                            }
                        })
                        .show();
            }
        });
    }

    private void downloadAndInstall(final String apkUrl, final String latest,
                                    final long expectedSize) {
        final ProgressDialog progress = new ProgressDialog(this);
        progress.setTitle("Downloading update v" + latest);
        progress.setMessage("Please wait\u2026 \u0d26\u0d2f\u0d35\u0d3e\u0d2f\u0d3f "
                + "\u0d15\u0d3e\u0d24\u0d4d\u0d24\u0d3f\u0d30\u0d3f\u0d15\u0d4d\u0d15\u0d42\u2026");
        progress.setProgressStyle(ProgressDialog.STYLE_HORIZONTAL);
        progress.setMax(100);
        progress.setCancelable(false);
        progress.show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                File file = new File(ShareFileProvider.sharedDir(MainActivity.this),
                        "assignment-checker-update.apk");
                try {
                    HttpURLConnection conn = (HttpURLConnection) new URL(apkUrl).openConnection();
                    conn.setConnectTimeout(15000);
                    conn.setReadTimeout(60000);
                    conn.setRequestProperty("User-Agent", "AssignmentChecker-Android");
                    conn.setInstanceFollowRedirects(true);
                    if (conn.getResponseCode() != 200) {
                        throw new IOException("HTTP " + conn.getResponseCode());
                    }
                    long total = conn.getContentLength();
                    if (total <= 0) total = expectedSize;
                    InputStream in = conn.getInputStream();
                    FileOutputStream out = new FileOutputStream(file);
                    byte[] buf = new byte[16384];
                    int n;
                    long done = 0;
                    int lastPct = -1;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                        done += n;
                        if (total > 0) {
                            final int pct = (int) Math.min(100, done * 100 / total);
                            if (pct != lastPct) {
                                lastPct = pct;
                                runOnUiThread(new Runnable() {
                                    @Override
                                    public void run() {
                                        progress.setProgress(pct);
                                    }
                                });
                            }
                        }
                    }
                    out.close();
                    in.close();
                    if (expectedSize > 0 && file.length() != expectedSize) {
                        throw new IOException("Download incomplete ("
                                + file.length() + "/" + expectedSize + " bytes)");
                    }
                    // Never hand an unverified file to the installer:
                    // package, newer versionCode and signing certificate
                    // must all match the installed app.
                    final String problem = verifyUpdateApk(file);
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            progress.dismiss();
                            if (problem == null) {
                                installApk(file);
                            } else {
                                file.delete();
                                updateFailedDialog(apkUrl, latest, expectedSize,
                                        "Update file did not verify: " + problem);
                            }
                        }
                    });
                } catch (final Exception e) {
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            progress.dismiss();
                            updateFailedDialog(apkUrl, latest, expectedSize,
                                    "Update download failed: " + e.getMessage());
                        }
                    });
                }
            }
        }).start();
    }

    private void updateFailedDialog(final String apkUrl, final String latest,
                                    final long expectedSize, String message) {
        new AlertDialog.Builder(this)
                .setTitle("Update failed")
                .setMessage(message + "\n\nYour saved assignments and comments are safe. "
                        + "Check internet and try again.")
                .setPositiveButton("Retry", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface dialog, int which) {
                        downloadAndInstall(apkUrl, latest, expectedSize);
                    }
                })
                .setNegativeButton("Later", null)
                .show();
    }

    /** Null when the downloaded APK is a genuine newer build of this app. */
    private String verifyUpdateApk(File file) {
        try {
            PackageManager pm = getPackageManager();
            int flags = Build.VERSION.SDK_INT >= 28
                    ? PackageManager.GET_SIGNING_CERTIFICATES
                    : PackageManager.GET_SIGNATURES;
            PackageInfo archive = pm.getPackageArchiveInfo(file.getAbsolutePath(), flags);
            if (archive == null) return "not a valid APK";
            if (!getPackageName().equals(archive.packageName)) {
                return "wrong app (" + archive.packageName + ")";
            }
            PackageInfo installed = pm.getPackageInfo(getPackageName(), flags);
            long archiveCode = Build.VERSION.SDK_INT >= 28
                    ? archive.getLongVersionCode() : archive.versionCode;
            long installedCode = Build.VERSION.SDK_INT >= 28
                    ? installed.getLongVersionCode() : installed.versionCode;
            if (archiveCode <= installedCode) {
                return "not newer than installed version";
            }
            Set<String> archiveCerts = certDigests(archive);
            Set<String> installedCerts = certDigests(installed);
            if (archiveCerts.isEmpty() || !archiveCerts.equals(installedCerts)) {
                return "signing certificate does not match";
            }
            return null;
        } catch (Exception e) {
            return String.valueOf(e.getMessage());
        }
    }

    private static Set<String> certDigests(PackageInfo info) throws Exception {
        Set<String> digests = new HashSet<String>();
        Signature[] signatures = null;
        if (Build.VERSION.SDK_INT >= 28) {
            SigningInfo signingInfo = info.signingInfo;
            if (signingInfo != null) signatures = signingInfo.getApkContentsSigners();
        } else {
            signatures = info.signatures;
        }
        if (signatures == null) return digests;
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        for (Signature signature : signatures) {
            byte[] hash = md.digest(signature.toByteArray());
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b & 0xff));
            digests.add(hex.toString());
        }
        return digests;
    }

    private void installApk(File file) {
        Uri uri = ShareFileProvider.uriForFile(file);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            startActivity(intent);
        } catch (Exception e) {
            toast("Cannot open installer: " + e.getMessage());
        }
    }


    /* ------------- email-attachment import (native -> web) -------------
     * Tutor opens/shares a student PDF or page photos from email.
     * Each content URI is copied immediately into app-private storage
     * (filesDir/imports/<id>/) because the URI permission may expire.
     * The web page polls Bridge.getPendingImport() on load and on the
     * 'assignmentchecker:nativeimport' CustomEvent, pulls file bytes in
     * <=512 KB base64 chunks, and calls clearPendingImport(id) only
     * after a successful/duplicate import. Until then the copied files
     * stay queued (surviving process death via meta.json), so a failed
     * import can be retried and a reload never duplicates. */

    private static class ImportFile {
        String name;
        String mimeType;
        File file;
        /** Linked-folder document id, when imported from there. */
        String sourceId;
    }

    private static class PendingImport {
        String id;
        long created;
        File dir;
        final List<ImportFile> files = new ArrayList<ImportFile>();
    }

    private File importsRoot() {
        File root = new File(getFilesDir(), "imports");
        if (!root.exists()) root.mkdirs();
        return root;
    }

    /** Extract attachment URIs from VIEW / SEND / SEND_MULTIPLE intents. */
    private static List<Uri> importUrisFromIntent(Intent intent) {
        List<Uri> uris = new ArrayList<Uri>();
        if (intent == null) return uris;
        String action = intent.getAction();
        try {
            if (Intent.ACTION_VIEW.equals(action)) {
                if (intent.getData() != null) uris.add(intent.getData());
            } else if (Intent.ACTION_SEND.equals(action)) {
                Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
                if (stream != null) uris.add(stream);
            } else if (Intent.ACTION_SEND_MULTIPLE.equals(action)) {
                ArrayList<Uri> streams =
                        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
                if (streams != null) uris.addAll(streams);
            }
            if (uris.isEmpty() && intent.getClipData() != null
                    && (Intent.ACTION_VIEW.equals(action)
                        || Intent.ACTION_SEND.equals(action)
                        || Intent.ACTION_SEND_MULTIPLE.equals(action))) {
                for (int i = 0; i < intent.getClipData().getItemCount(); i++) {
                    Uri u = intent.getClipData().getItemAt(i).getUri();
                    if (u != null) uris.add(u);
                }
            }
        } catch (Exception ignored) {
        }
        return uris;
    }

    private void handleImportIntent(final Intent intent) {
        final List<Uri> uris = importUrisFromIntent(intent);
        if (uris.isEmpty()) return;
        final String intentType = intent.getType();
        // Copy off the UI thread, but immediately: the temporary URI
        // grant is tied to this activity/intent.
        new Thread(new Runnable() {
            @Override
            public void run() {
                PendingImport pending = copyImportFiles(uris, intentType, null);
                if (pending == null || pending.files.isEmpty()) {
                    toast("Could not read that attachment. Try Share to Assignment Checker.");
                    return;
                }
                synchronized (pendingImports) {
                    pendingImports.add(pending);
                    Collections.sort(pendingImports, new Comparator<PendingImport>() {
                        @Override
                        public int compare(PendingImport a, PendingImport b) {
                            return a.created < b.created ? -1 : (a.created == b.created ? 0 : 1);
                        }
                    });
                }
                dispatchNativeImportEvent();
            }
        }).start();
    }

    private PendingImport copyImportFiles(List<Uri> uris, String intentType,
                                         List<String> sourceIds) {
        PendingImport pending = new PendingImport();
        pending.id = UUID.randomUUID().toString();
        pending.created = System.currentTimeMillis();
        pending.dir = new File(importsRoot(), pending.id);
        if (!pending.dir.mkdirs() && !pending.dir.exists()) return null;
        int index = 0;
        for (Uri uri : uris) {
            try {
                String name = queryDisplayName(uri);
                String mime = null;
                try {
                    mime = getContentResolver().getType(uri);
                } catch (Exception ignored) {
                }
                if (mime == null || mime.equals("application/octet-stream")) {
                    mime = mimeFromName(name, intentType);
                }
                if (name == null || name.trim().isEmpty()) {
                    name = "assignment-" + (index + 1) + extensionForMime(mime);
                }
                name = sanitizeFileName(name);
                if (!isSupportedImport(mime, name)) continue;
                if (mime == null) mime = mimeFromName(name, intentType);
                File dest = new File(pending.dir, index + "-" + name);
                InputStream in = getContentResolver().openInputStream(uri);
                if (in == null) continue;
                OutputStream out = new FileOutputStream(dest);
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                out.close();
                in.close();
                if (dest.length() == 0) {
                    dest.delete();
                    continue;
                }
                ImportFile f = new ImportFile();
                f.name = name;
                f.mimeType = mime == null ? "application/octet-stream" : mime;
                f.file = dest;
                int uriIndex = uris.indexOf(uri);
                if (sourceIds != null && uriIndex >= 0 && uriIndex < sourceIds.size()) {
                    f.sourceId = sourceIds.get(uriIndex);
                }
                pending.files.add(f);
                index++;
            } catch (Exception ignored) {
                // Skip unreadable attachment; others still import.
            }
        }
        if (pending.files.isEmpty()) {
            deleteRecursive(pending.dir);
            return null;
        }
        writeImportMeta(pending);
        return pending;
    }

    private String queryDisplayName(Uri uri) {
        Cursor cursor = null;
        try {
            cursor = getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                int col = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (col >= 0) {
                    String name = cursor.getString(col);
                    if (name != null && !name.trim().isEmpty()) return name;
                }
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        String segment = uri.getLastPathSegment();
        if (segment != null) {
            int slash = segment.lastIndexOf('/');
            if (slash >= 0) segment = segment.substring(slash + 1);
            if (segment.contains(".")) return segment;
        }
        return null;
    }

    private static boolean isSupportedImport(String mime, String name) {
        if (mime != null && (mime.equals("application/pdf") || mime.startsWith("image/"))) {
            return true;
        }
        String n = name == null ? "" : name.toLowerCase();
        return n.endsWith(".pdf") || n.endsWith(".jpg") || n.endsWith(".jpeg")
                || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".gif")
                || n.endsWith(".bmp") || n.endsWith(".heic") || n.endsWith(".heif");
    }

    private static String mimeFromName(String name, String intentType) {
        String n = name == null ? "" : name.toLowerCase();
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".bmp")) return "image/bmp";
        if (n.endsWith(".heic")) return "image/heic";
        if (n.endsWith(".heif")) return "image/heif";
        if (intentType != null && (intentType.equals("application/pdf")
                || intentType.startsWith("image/"))) {
            return intentType;
        }
        return null;
    }

    private static String extensionForMime(String mime) {
        if ("application/pdf".equals(mime)) return ".pdf";
        if ("image/png".equals(mime)) return ".png";
        if ("image/webp".equals(mime)) return ".webp";
        if (mime != null && mime.startsWith("image/")) return ".jpg";
        return ".pdf";
    }

    private void writeImportMeta(PendingImport pending) {
        try {
            JSONObject meta = new JSONObject();
            meta.put("id", pending.id);
            meta.put("created", pending.created);
            JSONArray files = new JSONArray();
            for (ImportFile f : pending.files) {
                JSONObject entry = new JSONObject();
                entry.put("name", f.name);
                entry.put("mimeType", f.mimeType);
                entry.put("file", f.file.getName());
                if (f.sourceId != null) entry.put("sourceId", f.sourceId);
                files.put(entry);
            }
            meta.put("files", files);
            FileOutputStream out = new FileOutputStream(new File(pending.dir, "meta.json"));
            out.write(meta.toString().getBytes("UTF-8"));
            out.close();
        } catch (Exception ignored) {
        }
    }

    /** Reload queued imports copied before a process death. */
    private void restorePendingImports() {
        try {
            File[] dirs = importsRoot().listFiles();
            if (dirs == null) return;
            synchronized (pendingImports) {
                for (File dir : dirs) {
                    if (!dir.isDirectory()) continue;
                    File metaFile = new File(dir, "meta.json");
                    if (!metaFile.exists()) continue;
                    try {
                        StringBuilder sb = new StringBuilder();
                        BufferedReader reader = new BufferedReader(new InputStreamReader(
                                new java.io.FileInputStream(metaFile), "UTF-8"));
                        String line;
                        while ((line = reader.readLine()) != null) sb.append(line);
                        reader.close();
                        JSONObject meta = new JSONObject(sb.toString());
                        PendingImport pending = new PendingImport();
                        pending.id = meta.optString("id", dir.getName());
                        pending.created = meta.optLong("created", dir.lastModified());
                        pending.dir = dir;
                        JSONArray files = meta.optJSONArray("files");
                        if (files != null) {
                            for (int i = 0; i < files.length(); i++) {
                                JSONObject entry = files.optJSONObject(i);
                                if (entry == null) continue;
                                File file = new File(dir, entry.optString("file", ""));
                                if (!file.exists() || file.length() == 0) continue;
                                ImportFile f = new ImportFile();
                                f.name = entry.optString("name", file.getName());
                                f.mimeType = entry.optString("mimeType",
                                        "application/octet-stream");
                                f.file = file;
                                f.sourceId = entry.optString("sourceId", null);
                                pending.files.add(f);
                            }
                        }
                        if (!pending.files.isEmpty()) pendingImports.add(pending);
                    } catch (Exception ignored) {
                    }
                }
                Collections.sort(pendingImports, new Comparator<PendingImport>() {
                    @Override
                    public int compare(PendingImport a, PendingImport b) {
                        return a.created < b.created ? -1 : (a.created == b.created ? 0 : 1);
                    }
                });
            }
        } catch (Exception ignored) {
        }
    }

    private void dispatchNativeImportEvent() {
        if (!pageLoaded || webView == null) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.dispatchEvent(new CustomEvent("
                                    + "'assignmentchecker:nativeimport'));",
                            null);
                }
            }
        });
    }


    /* ---------------- linked Google Drive folder (SAF) ----------------
       No Google password/OAuth in the app: the tutor picks the folder
       she/Chris created in Google Drive through Android's Storage
       Access Framework (ACTION_OPEN_DOCUMENT_TREE), we take a
       persistable read permission and remember the tree URI in
       app-private preferences. Listing/importing then goes through
       DocumentsContract; importing copies the file into the same
       pending-import queue as email/WhatsApp attachments, so the web
       duplicate warning + auto student-name pipeline runs unchanged.
       Whether a Drive folder appears in the picker depends on the
       Google Drive app's SAF provider on the tablet; sharing a PDF
       from Drive/WhatsApp to Assignment Checker remains the fallback. */

    private Uri linkedTreeUri() {
        String uri = getSharedPreferences("linkedfolder", MODE_PRIVATE)
                .getString("uri", null);
        if (uri == null || uri.isEmpty()) return null;
        Uri treeUri = Uri.parse(uri);
        // Permission may have been revoked (folder unshared/deleted).
        for (android.content.UriPermission perm
                : getContentResolver().getPersistedUriPermissions()) {
            if (perm.getUri().equals(treeUri) && perm.isReadPermission()) {
                return treeUri;
            }
        }
        return null;
    }

    private String linkedFolderName() {
        return getSharedPreferences("linkedfolder", MODE_PRIVATE)
                .getString("name", "");
    }

    private String queryTreeName(Uri treeUri) {
        Cursor cursor = null;
        try {
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            Uri docUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
            cursor = getContentResolver().query(docUri,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.trim().isEmpty()) return name;
            }
        } catch (Exception ignored) {
        } finally {
            if (cursor != null) cursor.close();
        }
        String segment = treeUri.getLastPathSegment();
        return segment == null ? "Linked folder" : segment;
    }

    private String linkedFolderJson() {
        try {
            JSONObject out = new JSONObject();
            Uri treeUri = linkedTreeUri();
            boolean saved = getSharedPreferences("linkedfolder", MODE_PRIVATE)
                    .getString("uri", null) != null;
            out.put("linked", treeUri != null);
            out.put("name", linkedFolderName());
            if (saved && treeUri == null) {
                out.put("error", "Folder access was removed. Please link the folder again.");
            }
            return out.toString();
        } catch (Exception e) {
            return "{\"linked\":false,\"name\":\"\"}";
        }
    }

    private void dispatchCustomEvent(final String eventName, final String detailJson) {
        if (!pageLoaded || webView == null) return;
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                if (webView != null) {
                    webView.evaluateJavascript(
                            "window.dispatchEvent(new CustomEvent("
                                    + jsString(eventName) + ",{detail:"
                                    + jsString(detailJson) + "}));",
                            null);
                }
            }
        });
    }

    private void dispatchLinkedFolderChanged() {
        dispatchCustomEvent("assignmentchecker:linkedfolderchanged",
                linkedFolderJson());
    }

    /** List PDF/image files in the linked folder (subfolders to depth 3). */
    private void listLinkedFolder() {
        new Thread(new Runnable() {
            @Override
            public void run() {
                JSONObject out = new JSONObject();
                try {
                    Uri treeUri = linkedTreeUri();
                    if (treeUri == null) {
                        out.put("ok", false);
                        out.put("name", linkedFolderName());
                        out.put("error", "No folder linked, or access was removed. "
                                + "Please link the Drive folder again.");
                        out.put("files", new JSONArray());
                        dispatchCustomEvent("assignmentchecker:linkedfolder",
                                out.toString());
                        return;
                    }
                    JSONArray files = new JSONArray();
                    // BFS over subfolders so Assignments/1-Inbox style
                    // structures work; capped to stay responsive.
                    List<String[]> queue = new ArrayList<String[]>();
                    queue.add(new String[]{
                            DocumentsContract.getTreeDocumentId(treeUri), "", "0"});
                    while (!queue.isEmpty() && files.length() < 200) {
                        String[] item = queue.remove(0);
                        String parentId = item[0];
                        String folder = item[1];
                        int depth = Integer.parseInt(item[2]);
                        Uri childrenUri = DocumentsContract
                                .buildChildDocumentsUriUsingTree(treeUri, parentId);
                        Cursor cursor = null;
                        try {
                            cursor = getContentResolver().query(childrenUri,
                                    new String[]{
                                            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                                            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                                            DocumentsContract.Document.COLUMN_MIME_TYPE,
                                            DocumentsContract.Document.COLUMN_SIZE,
                                            DocumentsContract.Document.COLUMN_LAST_MODIFIED},
                                    null, null, null);
                            while (cursor != null && cursor.moveToNext()
                                    && files.length() < 200) {
                                String docId = cursor.getString(0);
                                String name = cursor.getString(1);
                                String mime = cursor.getString(2);
                                long size = cursor.isNull(3) ? 0 : cursor.getLong(3);
                                long modified = cursor.isNull(4) ? 0 : cursor.getLong(4);
                                if (DocumentsContract.Document.MIME_TYPE_DIR.equals(mime)) {
                                    if (depth < 3) {
                                        queue.add(new String[]{docId,
                                                folder.isEmpty() ? name
                                                        : folder + "/" + name,
                                                String.valueOf(depth + 1)});
                                    }
                                    continue;
                                }
                                if (!isSupportedImport(mime, name)) continue;
                                JSONObject entry = new JSONObject();
                                entry.put("id", docId);
                                entry.put("name", name == null ? "assignment" : name);
                                entry.put("mimeType", mime == null
                                        ? mimeFromName(name, null) : mime);
                                entry.put("size", size);
                                entry.put("modified", modified);
                                if (!folder.isEmpty()) entry.put("folder", folder);
                                files.put(entry);
                            }
                        } finally {
                            if (cursor != null) cursor.close();
                        }
                    }
                    out.put("ok", true);
                    out.put("name", linkedFolderName());
                    out.put("files", files);
                } catch (SecurityException e) {
                    try {
                        out.put("ok", false);
                        out.put("name", linkedFolderName());
                        out.put("error", "Folder access was removed. "
                                + "Please link the Drive folder again.");
                        out.put("files", new JSONArray());
                    } catch (Exception ignored) {
                    }
                } catch (Exception e) {
                    try {
                        out.put("ok", false);
                        out.put("name", linkedFolderName());
                        out.put("error", "Could not read the linked folder: "
                                + e.getMessage());
                        out.put("files", new JSONArray());
                    } catch (Exception ignored) {
                    }
                }
                dispatchCustomEvent("assignmentchecker:linkedfolder", out.toString());
            }
        }).start();
    }

    /** Copy one linked-folder file into the pending-import queue. */
    private void importLinkedFile(final String documentId) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                Uri treeUri = linkedTreeUri();
                if (treeUri == null || documentId == null || documentId.isEmpty()) {
                    toast("Folder access was removed. Please link the folder again.");
                    dispatchLinkedFolderChanged();
                    return;
                }
                Uri docUri = DocumentsContract.buildDocumentUriUsingTree(
                        treeUri, documentId);
                List<Uri> uris = new ArrayList<Uri>();
                uris.add(docUri);
                List<String> sourceIds = new ArrayList<String>();
                sourceIds.add(documentId);
                PendingImport pending = copyImportFiles(uris, null, sourceIds);
                if (pending == null || pending.files.isEmpty()) {
                    toast("Could not read that file from the linked folder. "
                            + "Try Share to Assignment Checker from Drive.");
                    return;
                }
                synchronized (pendingImports) {
                    pendingImports.add(pending);
                    Collections.sort(pendingImports, new Comparator<PendingImport>() {
                        @Override
                        public int compare(PendingImport a, PendingImport b) {
                            return a.created < b.created ? -1
                                    : (a.created == b.created ? 0 : 1);
                        }
                    });
                }
                dispatchNativeImportEvent();
            }
        }).start();
    }

    private static void deleteRecursive(File file) {
        if (file == null || !file.exists()) return;
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        file.delete();
    }

    /** One in-progress chunked transfer from the web app. */
    private static class Transfer {
        String fileName;
        String mimeType;
        File file;
        FileOutputStream out;
    }

    /**
     * JS bridge. All save/share methods return a JSON string:
     * {"ok":bool,"detail":str} except isAndroidApp/getAppVersion/beginFile.
     * See README.md contract.
     */
    public class Bridge {
        private final Map<String, Transfer> transfers = new HashMap<String, Transfer>();

        @JavascriptInterface
        public boolean isAndroidApp() {
            return true;
        }

        @JavascriptInterface
        public String getAppVersion() {
            return appVersion();
        }

        @JavascriptInterface
        public void checkForUpdates(boolean manual) {
            maybeCheckForUpdates(manual);
        }

        @JavascriptInterface
        public void reportError(String message) {
            toast(message);
        }

        @JavascriptInterface
        public String saveBase64File(String fileName, String mimeType, String base64) {
            return oneShot(fileName, mimeType, base64, "save", null);
        }

        @JavascriptInterface
        public String shareBase64File(String fileName, String mimeType, String base64, String title) {
            return oneShot(fileName, mimeType, base64, "share", title);
        }

        @JavascriptInterface
        public String saveAndShareBase64File(String fileName, String mimeType, String base64, String title) {
            return oneShot(fileName, mimeType, base64, "saveAndShare", title);
        }

        private String oneShot(String fileName, String mimeType, String base64,
                               String action, String title) {
            try {
                String id = beginFile(fileName, mimeType);
                String r = appendChunk(id, base64);
                if (!r.contains("\"ok\":true")) return r;
                return finishFile(id, action, title);
            } catch (Exception e) {
                return jsonResult(false, String.valueOf(e.getMessage()));
            }
        }

        /** Start a chunked transfer; returns transfer id ("" on failure). */
        @JavascriptInterface
        public synchronized String beginFile(String fileName, String mimeType) {
            try {
                Transfer t = new Transfer();
                t.fileName = sanitizeFileName(fileName);
                t.mimeType = (mimeType == null || mimeType.isEmpty())
                        ? "application/octet-stream" : mimeType;
                t.file = new File(ShareFileProvider.sharedDir(MainActivity.this), t.fileName);
                t.out = new FileOutputStream(t.file);
                String id = UUID.randomUUID().toString();
                transfers.put(id, t);
                return id;
            } catch (Exception e) {
                toast("Export failed: " + e.getMessage());
                return "";
            }
        }

        /** Append one base64 chunk (raw base64, no data: prefix needed). */
        @JavascriptInterface
        public synchronized String appendChunk(String id, String base64Chunk) {
            Transfer t = transfers.get(id);
            if (t == null) return jsonResult(false, "Unknown transfer id");
            try {
                t.out.write(decodeBase64(base64Chunk));
                return jsonResult(true, "chunk ok");
            } catch (Exception e) {
                return jsonResult(false, String.valueOf(e.getMessage()));
            }
        }

        /** action: "save" | "share" | "saveAndShare". */
        @JavascriptInterface
        public synchronized String finishFile(String id, String action, String title) {
            Transfer t = transfers.remove(id);
            if (t == null) return jsonResult(false, "Unknown transfer id");
            try {
                t.out.close();
                String detail = t.fileName;
                if ("save".equals(action) || "saveAndShare".equals(action)) {
                    detail = saveToDownloads(t.fileName, t.mimeType, t.file);
                    toast("Saved to " + detail);
                }
                if ("share".equals(action) || "saveAndShare".equals(action)) {
                    shareFile(t.file, t.mimeType, title);
                }
                return jsonResult(true, detail);
            } catch (Exception e) {
                toast("Export failed: " + e.getMessage());
                return jsonResult(false, String.valueOf(e.getMessage()));
            }
        }


        /* ---- email-attachment import bridge (web contract) ---- */

        /**
         * Oldest queued import as JSON string:
         * {"id":"...","files":[{"name":..,"mimeType":..,"size":..,
         * "chunkCount":..}]} or "" when nothing is pending. File bytes
         * are pulled via getPendingImportChunk (<=512 KB base64 each),
         * never as one huge string.
         */
        @JavascriptInterface
        public String getPendingImport() {
            synchronized (pendingImports) {
                if (pendingImports.isEmpty()) return "";
                PendingImport pending = pendingImports.get(0);
                try {
                    JSONObject out = new JSONObject();
                    out.put("id", pending.id);
                    JSONArray files = new JSONArray();
                    for (ImportFile f : pending.files) {
                        JSONObject entry = new JSONObject();
                        entry.put("name", f.name);
                        entry.put("mimeType", f.mimeType);
                        entry.put("size", f.file.length());
                        if (f.sourceId != null) entry.put("sourceId", f.sourceId);
                        entry.put("chunkCount", (int) Math.max(1,
                                (f.file.length() + IMPORT_CHUNK_BYTES - 1)
                                        / IMPORT_CHUNK_BYTES));
                        files.put(entry);
                    }
                    out.put("files", files);
                    return out.toString();
                } catch (Exception e) {
                    return "";
                }
            }
        }

        /** One base64 chunk of a pending import file ("" on error). */
        @JavascriptInterface
        public String getPendingImportChunk(String importId, int fileIndex, int chunkIndex) {
            PendingImport pending = null;
            synchronized (pendingImports) {
                for (PendingImport candidate : pendingImports) {
                    if (candidate.id.equals(importId)) {
                        pending = candidate;
                        break;
                    }
                }
            }
            if (pending == null || fileIndex < 0 || fileIndex >= pending.files.size()
                    || chunkIndex < 0) {
                return "";
            }
            RandomAccessFile raf = null;
            try {
                File file = pending.files.get(fileIndex).file;
                long offset = (long) chunkIndex * IMPORT_CHUNK_BYTES;
                if (offset >= file.length()) return "";
                int length = (int) Math.min(IMPORT_CHUNK_BYTES, file.length() - offset);
                byte[] bytes = new byte[length];
                raf = new RandomAccessFile(file, "r");
                raf.seek(offset);
                raf.readFully(bytes);
                return Base64.encodeToString(bytes, Base64.NO_WRAP);
            } catch (Exception e) {
                return "";
            } finally {
                if (raf != null) {
                    try { raf.close(); } catch (Exception ignored) { }
                }
            }
        }

        /**
         * Called by the page only after a successful/duplicate import.
         * Deletes the copied files; if another import is queued, signals
         * the page to poll again. On import failure the page does not
         * call this, so the files remain for retry.
         */
        @JavascriptInterface
        public String clearPendingImport(String importId) {
            PendingImport removed = null;
            synchronized (pendingImports) {
                for (int i = 0; i < pendingImports.size(); i++) {
                    if (pendingImports.get(i).id.equals(importId)) {
                        removed = pendingImports.remove(i);
                        break;
                    }
                }
            }
            if (removed == null) return jsonResult(false, "Unknown import id");
            deleteRecursive(removed.dir);
            synchronized (pendingImports) {
                if (!pendingImports.isEmpty()) dispatchNativeImportEvent();
            }
            return jsonResult(true, "import cleared");
        }


        /* ---- linked Drive folder bridge (web contract) ---- */

        @JavascriptInterface
        public void linkDriveFolder() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
                        startActivityForResult(intent, REQ_LINK_FOLDER);
                    } catch (Exception e) {
                        toast("No folder picker available on this tablet");
                    }
                }
            });
        }

        @JavascriptInterface
        public String getLinkedFolder() {
            return linkedFolderJson();
        }

        @JavascriptInterface
        public void requestLinkedFolderList() {
            listLinkedFolder();
        }

        @JavascriptInterface
        public void importLinkedFile(String documentId) {
            MainActivity.this.importLinkedFile(documentId);
        }

        @JavascriptInterface
        public void unlinkDriveFolder() {
            try {
                String uri = getSharedPreferences("linkedfolder", MODE_PRIVATE)
                        .getString("uri", null);
                if (uri != null) {
                    getContentResolver().releasePersistableUriPermission(
                            Uri.parse(uri), Intent.FLAG_GRANT_READ_URI_PERMISSION);
                }
            } catch (Exception ignored) {
            }
            getSharedPreferences("linkedfolder", MODE_PRIVATE).edit().clear().apply();
            dispatchLinkedFolderChanged();
        }

        @JavascriptInterface
        public synchronized String abortFile(String id) {
            Transfer t = transfers.remove(id);
            if (t == null) return jsonResult(false, "Unknown transfer id");
            try {
                t.out.close();
                t.file.delete();
            } catch (Exception ignored) {
            }
            return jsonResult(true, "aborted");
        }
    }
}
