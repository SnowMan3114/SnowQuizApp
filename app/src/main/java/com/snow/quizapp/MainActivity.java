package com.snow.quizapp;

import android.app.Activity;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.webkit.JavascriptInterface;
import android.webkit.PrintDocumentAdapter;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebSettings;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

public class MainActivity extends Activity {
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private static final long MIN_SPLASH_MS = 5000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ValueCallback<Uri[]> filePathCallback;
    private WebView webView;
    private WebView reportWebView;
    private View loadingOverlay;
    private boolean pageLoaded = false;
    private boolean minimumTimePassed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(7, 21, 46));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.rgb(7, 21, 46));
        root.addView(webView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        loadingOverlay = createLoadingOverlay();
        root.addView(loadingOverlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        handler.postDelayed(() -> {
            minimumTimePassed = true;
            hideLoadingIfReady();
        }, MIN_SPLASH_MS);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        webView.addJavascriptInterface(new ReportPrinter(), "SnowQuizPrinter");

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                return handleExternalLink(request.getUrl());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleExternalLink(Uri.parse(url));
            }

            private boolean handleExternalLink(Uri uri) {
                String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase();
                if ("http".equals(scheme) || "https".equals(scheme) ||
                        "tel".equals(scheme) || "mailto".equals(scheme)) {
                    try {
                        Intent intent;
                        if ("mailto".equals(scheme)) {
                            intent = new Intent(Intent.ACTION_SENDTO, uri);
                        } else {
                            intent = new Intent(Intent.ACTION_VIEW, uri);
                        }
                        startActivity(intent);
                    } catch (Exception e) {
                        try {
                            Intent browser = new Intent(Intent.ACTION_VIEW, uri);
                            startActivity(browser);
                        } catch (Exception ignored) { }
                    }
                    return true;
                }
                return false;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                pageLoaded = true;
                hideLoadingIfReady();
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback,
                                             FileChooserParams params) {
                if (filePathCallback != null) {
                    filePathCallback.onReceiveValue(null);
                }
                filePathCallback = callback;
                Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                        "application/pdf",
                        "application/json",
                        "text/plain"
                });
                try {
                    startActivityForResult(intent, FILE_CHOOSER_REQUEST);
                } catch (Exception e) {
                    filePathCallback = null;
                    callback.onReceiveValue(null);
                    return false;
                }
                return true;
            }
        });
        webView.loadUrl("file:///android_asset/index.html");
    }


    private class ReportPrinter {
        @JavascriptInterface
        public void printReport(String reportHtml) {
            if (reportHtml == null || reportHtml.length() > 500000) return;
            runOnUiThread(() -> {
                try {
                    if (reportWebView != null) {
                        reportWebView.destroy();
                    }
                    reportWebView = new WebView(MainActivity.this);
                    reportWebView.getSettings().setJavaScriptEnabled(false);
                    reportWebView.setWebViewClient(new WebViewClient() {
                        @Override
                        public void onPageFinished(WebView view, String url) {
                            PrintManager printManager = (PrintManager) getSystemService(PRINT_SERVICE);
                            if (printManager == null) return;
                            PrintDocumentAdapter adapter = view.createPrintDocumentAdapter("SnowQuizStudentReport");
                            PrintAttributes attributes = new PrintAttributes.Builder()
                                    .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                                    .setResolution(new PrintAttributes.Resolution("snowquiz", "Snow Quiz", 300, 300))
                                    .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                                    .build();
                            printManager.print("Snow Quiz Student Report", adapter, attributes);
                        }
                    });
                    reportWebView.loadDataWithBaseURL("file:///android_asset/", reportHtml,
                            "text/html", "UTF-8", null);
                } catch (Exception e) {
                    android.widget.Toast.makeText(MainActivity.this,
                            "Unable to prepare the report for printing.", android.widget.Toast.LENGTH_LONG).show();
                }
            });
        }
    }

    private View createLoadingOverlay() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setGravity(Gravity.CENTER);
        panel.setPadding(32, 32, 32, 32);
        GradientDrawable background = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                new int[]{Color.rgb(27, 79, 139), Color.rgb(7, 21, 46)});
        panel.setBackground(background);

        TextView cap = new TextView(this);
        cap.setText("🎓");
        cap.setTextSize(58);
        cap.setGravity(Gravity.CENTER);
        panel.addView(cap, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = new TextView(this);
        title.setText("SNOW QUIZ APP");
        title.setTextColor(Color.rgb(248, 207, 99));
        title.setTextSize(27);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setLetterSpacing(0.08f);
        title.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        titleParams.topMargin = 18;
        panel.addView(title, titleParams);

        TextView subtitle = new TextView(this);
        subtitle.setText("LEARN  •  PRACTISE  •  EXCEL");
        subtitle.setTextColor(Color.rgb(219, 232, 249));
        subtitle.setTextSize(12);
        subtitle.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams subtitleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        subtitleParams.topMargin = 9;
        panel.addView(subtitle, subtitleParams);

        ProgressBar progress = new ProgressBar(this);
        progress.setIndeterminate(true);
        LinearLayout.LayoutParams progressParams = new LinearLayout.LayoutParams(58, 58);
        progressParams.topMargin = 38;
        progressParams.bottomMargin = 17;
        progressParams.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(progress, progressParams);

        TextView loading = new TextView(this);
        loading.setText("Loading App...");
        loading.setTextColor(Color.WHITE);
        loading.setTextSize(17);
        loading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        loading.setGravity(Gravity.CENTER);
        panel.addView(loading, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView wait = new TextView(this);
        wait.setText("Please wait while we prepare your learning space");
        wait.setTextColor(Color.rgb(194, 211, 234));
        wait.setTextSize(12);
        wait.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams waitParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        waitParams.topMargin = 10;
        panel.addView(wait, waitParams);
        return panel;
    }

    private void hideLoadingIfReady() {
        if (pageLoaded && minimumTimePassed && loadingOverlay != null) {
            loadingOverlay.animate().alpha(0f).setDuration(250).withEndAction(() -> {
                if (loadingOverlay != null) loadingOverlay.setVisibility(View.GONE);
            }).start();
        }
    }

    @Override
    public void onBackPressed() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Exit Snow Quiz App")
                .setMessage("Do you want to exit?")
                .setPositiveButton("Yes", (dialog, which) -> finish())
                .setNegativeButton("No", (dialog, which) -> dialog.dismiss())
                .setCancelable(true)
                .show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_CHOOSER_REQUEST && filePathCallback != null) {
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null) {
                results = new Uri[]{data.getData()};
            }
            filePathCallback.onReceiveValue(results);
            filePathCallback = null;
        }
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacksAndMessages(null);
        if (filePathCallback != null) {
            filePathCallback.onReceiveValue(null);
            filePathCallback = null;
        }
        if (webView != null) webView.destroy();
        if (reportWebView != null) reportWebView.destroy();
        super.onDestroy();
    }
}
