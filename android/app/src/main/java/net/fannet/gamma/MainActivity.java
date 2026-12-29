package net.fannet.gamma;

import android.app.Activity;
import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.webkit.CookieManager;
import android.webkit.JsResult;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.core.content.FileProvider;

import java.io.File;
import java.util.ArrayList;

/**
 * Fannet Android test build: the live Fannet app (https://app.fannet.co) shown full screen.
 * Nothing is bundled, so every web release is in the phone app at once and the screens are
 * exactly the web screens. Links to other sites, email and messages open outside the app.
 */
public class MainActivity extends Activity {
    private static final String HOST = "app.fannet.co";
    private static final String START = "https://" + HOST + "/";
    private WebView web;
    private boolean offlineShown = false;

    // Photo picking for <input type="file"> (ID photo, selfie, profile photo)
    private static final int REQ_FILE = 41;
    private static final int REQ_CAMERA_FOR_FILE = 42;
    private static final int REQ_CAMERA_FOR_PAGE = 43;
    private ValueCallback<Uri[]> fileCallback;
    private WebChromeClient.FileChooserParams fileParams;
    private Uri cameraUri;
    private PermissionRequest pagePermission;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // keeps the user signed in (local storage)
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setUserAgentString(s.getUserAgentString() + " FannetAndroid/" + BuildConfig.VERSION_NAME);
        CookieManager.getInstance().setAcceptCookie(true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri u = request.getUrl();
                String scheme = u.getScheme() == null ? "" : u.getScheme();
                if (("https".equals(scheme) || "http".equals(scheme)) && HOST.equals(u.getHost())) {
                    return false;                                  // our own pages stay in the app
                }
                if ("about".equals(scheme) || "data".equals(scheme)) return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, u)); } catch (Exception ignored) { }
                return true;                                       // other links open outside
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                if (url != null && url.startsWith("https://")) offlineShown = false;
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame() && !offlineShown) {
                    offlineShown = true;
                    view.loadDataWithBaseURL(null, OFFLINE, "text/html", "utf-8", null);
                }
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onJsAlert(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this).setMessage(message)
                        .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                        .setOnCancelListener(d -> result.cancel()).show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView view, String url, String message, final JsResult result) {
                new AlertDialog.Builder(MainActivity.this).setMessage(message)
                        .setPositiveButton(android.R.string.ok, (d, w) -> result.confirm())
                        .setNegativeButton(android.R.string.cancel, (d, w) -> result.cancel())
                        .setOnCancelListener(d -> result.cancel()).show();
                return true;
            }

            /** Photo / Upload buttons on the page: open the camera or the phone's photo picker. */
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                fileParams = params;
                if (params.isCaptureEnabled() && !hasCamera()) {
                    requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_FOR_FILE);
                } else {
                    openChooser();
                }
                return true;
            }

            /** In-page camera (live selfie preview): ask Android for the camera, then let the page use it. */
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                boolean wantsCamera = false;
                for (String r : request.getResources()) if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(r)) wantsCamera = true;
                if (!wantsCamera || !HOST.equals(request.getOrigin().getHost())) { request.deny(); return; }
                if (hasCamera()) { request.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE}); return; }
                pagePermission = request;
                requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA_FOR_PAGE);
            }
        });

        setContentView(web);
        if (savedInstanceState != null) web.restoreState(savedInstanceState);
        else web.loadUrl(START);
    }

    private boolean hasCamera() {
        return checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED;
    }

    /** Camera intent that saves a full-size photo into this app's cache, or null if there is no camera app. */
    private Intent cameraIntent() {
        if (!hasCamera()) return null;
        try {
            File dir = new File(getCacheDir(), "photos");
            if (!dir.exists()) dir.mkdirs();
            File[] old = dir.listFiles();
            if (old != null) for (File f : old) f.delete();      // keep only the newest photo
            File f = new File(dir, "photo-" + System.currentTimeMillis() + ".jpg");
            cameraUri = FileProvider.getUriForFile(this, getPackageName() + ".photos", f);
            Intent i = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
            i.putExtra(MediaStore.EXTRA_OUTPUT, cameraUri);
            i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
            return i;
        } catch (Exception e) {
            cameraUri = null;
            return null;
        }
    }

    /** "Take photo" opens the camera straight away; "Upload" opens the gallery, with the camera also offered. */
    private void openChooser() {
        if (fileCallback == null) return;
        Intent cam = cameraIntent();
        Intent go;
        if (fileParams != null && fileParams.isCaptureEnabled() && cam != null) {
            go = cam;
        } else {
            Intent pick = new Intent(Intent.ACTION_GET_CONTENT);
            pick.addCategory(Intent.CATEGORY_OPENABLE);
            pick.setType("image/*");
            go = Intent.createChooser(pick, null);
            if (cam != null) go.putExtra(Intent.EXTRA_INITIAL_INTENTS, new Intent[]{cam});
        }
        try {
            startActivityForResult(go, REQ_FILE);
        } catch (Exception e) {
            fileCallback.onReceiveValue(null);
            fileCallback = null;
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FILE || fileCallback == null) return;
        Uri[] result = null;
        if (resultCode == RESULT_OK) {
            if (data != null && data.getClipData() != null) {
                ArrayList<Uri> list = new ArrayList<>();
                for (int i = 0; i < data.getClipData().getItemCount(); i++) list.add(data.getClipData().getItemAt(i).getUri());
                result = list.toArray(new Uri[0]);
            } else if (data != null && data.getData() != null) {
                result = new Uri[]{data.getData()};
            } else if (cameraUri != null) {
                result = new Uri[]{cameraUri};                    // camera saved to our file
            }
        }
        fileCallback.onReceiveValue(result);
        fileCallback = null;
        fileParams = null;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        boolean ok = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_CAMERA_FOR_FILE) {
            openChooser();                                        // without the camera this still offers the gallery
        } else if (requestCode == REQ_CAMERA_FOR_PAGE && pagePermission != null) {
            if (ok) pagePermission.grant(new String[]{PermissionRequest.RESOURCE_VIDEO_CAPTURE});
            else pagePermission.deny();
            pagePermission = null;
        }
    }

    /** Shown when the phone has no connection; the button tries the live app again. */
    private static final String OFFLINE =
            "<!doctype html><meta name='viewport' content='width=device-width,initial-scale=1'>"
            + "<body style='margin:0;font-family:sans-serif;background:#0F172A;color:#fff;display:flex;"
            + "align-items:center;justify-content:center;height:100vh;text-align:center'>"
            + "<div><div style='font-size:22px;font-weight:700;margin-bottom:8px'>Fannet</div>"
            + "<div style='opacity:.8;margin-bottom:20px'>No connection. Check your internet and try again.</div>"
            + "<button onclick=\"location.href='" + START + "'\" style='font-size:16px;padding:10px 24px;"
            + "border:0;border-radius:8px;background:#fff;color:#0F172A'>Try again</button></div></body>";

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        web.saveState(outState);
    }

    @Override
    protected void onPause() {
        super.onPause();
        CookieManager.getInstance().flush();
    }

    @Override
    public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
