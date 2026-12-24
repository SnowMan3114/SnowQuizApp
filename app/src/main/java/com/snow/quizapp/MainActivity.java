package com.snow.quizapp;

import android.app.Activity;
import android.print.PrintAttributes;
import android.print.PrintManager;
import android.webkit.JavascriptInterface;
import android.print.PrintDocumentAdapter;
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
import android.content.SharedPreferences;
import org.json.JSONObject;
import java.util.HashMap;
import java.util.Map;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseUser;
import com.google.firebase.auth.PhoneAuthCredential;
import com.google.firebase.auth.PhoneAuthOptions;
import com.google.firebase.auth.PhoneAuthProvider;
import java.util.concurrent.TimeUnit;
import com.google.firebase.firestore.FirebaseFirestore;

public class MainActivity extends Activity {
    private static final int FILE_CHOOSER_REQUEST = 1001;
    private static final long MIN_SPLASH_MS = 5000L;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private ValueCallback<Uri[]> filePathCallback;
    private WebView webView;
    private WebView reportWebView;
    private FirebaseAuth firebaseAuth;
    private FirebaseFirestore firestore;
    private SharedPreferences authPrefs;
    private View loadingOverlay;
    private boolean pageLoaded = false;
    private boolean minimumTimePassed = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.rgb(7, 21, 46));

        webView = new WebView(this);
        webView.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_YES);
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
        settings.setSaveFormData(true);
        settings.setAllowFileAccess(true);
        firebaseAuth = FirebaseAuth.getInstance();
        firestore = FirebaseFirestore.getInstance();
        authPrefs = getSharedPreferences("snow_quiz_auth", MODE_PRIVATE);
        webView.addJavascriptInterface(new ReportPrinter(), "SnowQuizPrinter");
        webView.addJavascriptInterface(new FirebaseBridge(), "SnowFirebase");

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
                Intent intent;
                try {
                    intent = params.createIntent();
                } catch (Exception chooserError) {
                    intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("*/*");
                }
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



    private class FirebaseBridge {
        private String pendingPhoneVerificationId = "";
        private PhoneAuthProvider.ForceResendingToken pendingPhoneResendToken;
        private String pendingTeacherPhone = "";

        private void send(String callback, JSONObject result) {
            if (callback == null || !callback.matches("[A-Za-z_$][A-Za-z0-9_$]*")) return;
            final String payload = JSONObject.quote(result.toString());
            runOnUiThread(() -> {
                if (webView != null) webView.evaluateJavascript(
                        "window." + callback + " && window." + callback + "(" + payload + ")", null);
            });
        }

        private JSONObject sessionJson(FirebaseUser user, String role, boolean offline) throws Exception {
            JSONObject session = new JSONObject();
            session.put("uid", user.getUid());
            session.put("email", authPrefs.getString("loginDisplay", user.getEmail() == null ? "" : user.getEmail()));
            session.put("role", role);
            session.put("offline", offline);
            return session;
        }

        @JavascriptInterface
        public String getSession() {
            FirebaseUser user = firebaseAuth.getCurrentUser();
            if (user == null) return "";
            String role = authPrefs.getString("role", "");
            if (!"student".equals(role) && !"teacher".equals(role) && !"admin".equals(role)) return "";
            if ("admin".equals(role) && (user.getEmail() == null || !"charlestoh1@gmail.com".equalsIgnoreCase(user.getEmail()) || !user.isEmailVerified())) return "";
            try { return sessionJson(user, role, !isNetworkAvailable()).toString(); }
            catch (Exception e) { return ""; }
        }

        private String studentAuthEmail(String value) {
            if (value == null) return null;
            String id = value.trim().toLowerCase(java.util.Locale.ROOT);
            // Allow existing student accounts to keep signing in with their old email address.
            if (id.contains("@")) return id.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") ? id : null;
            if (!id.matches("^[a-z0-9._]{3,20}$")) return null;
            return id + "@students.snowquiz.app";
        }

        @JavascriptInterface
        public void signIn(String loginId, String password, String requestedRole, String callback) {
            if (loginId == null || password == null || requestedRole == null ||
                    (!"student".equals(requestedRole) && !"teacher".equals(requestedRole) && !"admin".equals(requestedRole))) {
                send(callback, error("Please enter valid sign-in details.")); return;
            }
            String authEmail = "student".equals(requestedRole) ? studentAuthEmail(loginId) : loginId.trim();
            if ("admin".equals(requestedRole) && !"charlestoh1@gmail.com".equalsIgnoreCase(authEmail)) { send(callback, error("Use the authorised administrator email address.")); return; }
            if (authEmail == null) { send(callback, error("Enter a username (3–20 letters, numbers, dots or underscores) and password.")); return; }
            firebaseAuth.signInWithEmailAndPassword(authEmail, password)
                .addOnSuccessListener(authResult -> {
                    FirebaseUser user = authResult.getUser();
                    if (user == null) { send(callback, error("Unable to read account.")); return; }
                    if ("admin".equals(requestedRole)) {
                        String signedInEmail = user.getEmail() == null ? "" : user.getEmail();
                        if (!"charlestoh1@gmail.com".equalsIgnoreCase(signedInEmail)) {
                            firebaseAuth.signOut();
                            send(callback, error("Use the authorised administrator email address."));
                            return;
                        }
                        if (!user.isEmailVerified()) {
                            user.sendEmailVerification()
                                .addOnSuccessListener(unused -> {
                                    firebaseAuth.signOut();
                                    send(callback, error("A verification email has been sent to charlestoh1@gmail.com. Open that email and follow its verification link, then sign in again."));
                                })
                                .addOnFailureListener(e -> {
                                    firebaseAuth.signOut();
                                    send(callback, error("Could not send the verification email. Please check your internet connection and try again."));
                                });
                            return;
                        }
                    }
                    firestore.collection("users").document(user.getUid()).get()
                        .addOnSuccessListener(snapshot -> {
                            String actualRole = snapshot.getString("role");
                            if ("teacher".equals(requestedRole) && "teacher".equals(actualRole) &&
                                    Boolean.TRUE.equals(snapshot.getBoolean("emailVerificationRequired")) && !user.isEmailVerified()) {
                                user.sendEmailVerification().addOnCompleteListener(task -> {
                                    firebaseAuth.signOut();
                                    send(callback, error("Please verify your teacher email using the link sent to your inbox, then sign in again. A fresh verification link has also been requested."));
                                });
                                return;
                            }
                            if ("admin".equals(requestedRole) && (!"charlestoh1@gmail.com".equalsIgnoreCase(user.getEmail() == null ? "" : user.getEmail()) || !user.isEmailVerified())) {
                                firebaseAuth.signOut();
                                send(callback, error("The administrator email must be verified before administrator access is allowed."));
                                return;
                            }
                            if (!requestedRole.equals(actualRole)) {
                                firebaseAuth.signOut();
                                send(callback, error("This account is not registered as a " + requestedRole + "."));
                                return;
                            }
                            authPrefs.edit().putString("role", actualRole).putString("loginDisplay", "student".equals(actualRole) ? loginId.trim() : user.getEmail()).putString("authEmail", user.getEmail() == null ? "" : user.getEmail()).putString("accountUid", user.getUid()).apply();
                            try {
                                JSONObject out = new JSONObject();
                                out.put("ok", true);
                                out.put("message", "Signed in successfully.");
                                out.put("session", sessionJson(user, actualRole, false));
                                send(callback, out);
                            } catch (Exception e) { send(callback, error("Could not prepare account session.")); }
                        })
                        .addOnFailureListener(e -> {
                            // Firebase Authentication has already accepted the credentials.
                            // If this exact account was previously verified on this device,
                            // keep its cached role and allow a clearly marked offline session.
                            String cachedRole = authPrefs.getString("role", "");
                            String cachedUid = authPrefs.getString("accountUid", "");
                            String cachedDisplay = authPrefs.getString("loginDisplay", "");
                            boolean sameCachedAccount = user.getUid().equals(cachedUid);
                            // Backward compatibility for accounts signed in before accountUid
                            // was stored by the app.
                            if (!sameCachedAccount && cachedUid.isEmpty() && !cachedDisplay.isEmpty()) {
                                String expectedDisplay = "student".equals(requestedRole)
                                        ? loginId.trim() : (user.getEmail() == null ? "" : user.getEmail());
                                sameCachedAccount = cachedDisplay.equalsIgnoreCase(expectedDisplay);
                            }
                            boolean validCachedRole = sameCachedAccount && requestedRole.equals(cachedRole);
                            if ("admin".equals(requestedRole)) {
                                validCachedRole = validCachedRole
                                        && "charlestoh1@gmail.com".equalsIgnoreCase(user.getEmail() == null ? "" : user.getEmail())
                                        && user.isEmailVerified();
                            }
                            if (validCachedRole) {
                                try {
                                    authPrefs.edit().putString("accountUid", user.getUid()).apply();
                                    JSONObject out = new JSONObject();
                                    out.put("ok", true);
                                    out.put("message", "Signed in successfully. Using your previously verified account role while offline.");
                                    out.put("session", sessionJson(user, cachedRole, true));
                                    send(callback, out);
                                } catch (Exception sessionError) {
                                    send(callback, error("Your account was authenticated, but the offline session could not be prepared. Please try again."));
                                }
                                return;
                            }
                            // Do not report a generic sign-in failure when the password was
                            // accepted. A new device must still verify the account role online.
                            firebaseAuth.signOut();
                            send(callback, error("Your password was accepted, but the app could not verify your account role because the database is temporarily unavailable. Please try again when connected."));
                        });
                })
                .addOnFailureListener(e -> {
                    String message = friendlyAuthError(e);
                    if ("student".equals(requestedRole)) {
                        message = message.replace("Email or password", "Username or password")
                                .replace("email, password", "username, password");
                    }
                    send(callback, error(message));
                });
        }

        @JavascriptInterface
        public void startTeacherPhoneVerification(String phoneNumber, String callback) {
            if (phoneNumber == null || !phoneNumber.matches("^\\+[1-9][0-9]{7,14}$")) {
                send(callback, error("Enter a valid phone number in international format, for example +233241234567."));
                return;
            }
            if (!isNetworkAvailable()) {
                send(callback, error("Connect to the internet before requesting an SMS verification code."));
                return;
            }
            pendingPhoneVerificationId = "";
            pendingPhoneResendToken = null;
            pendingTeacherPhone = phoneNumber;
            PhoneAuthOptions options = PhoneAuthOptions.newBuilder(firebaseAuth)
                    .setPhoneNumber(phoneNumber)
                    .setTimeout(60L, TimeUnit.SECONDS)
                    .setActivity(MainActivity.this)
                    .setCallbacks(new PhoneAuthProvider.OnVerificationStateChangedCallbacks() {
                        @Override
                        public void onVerificationCompleted(PhoneAuthCredential credential) {
                            // Keep manual code entry as the confirmation step in the registration screen.
                        }

                        @Override
                        public void onVerificationFailed(com.google.firebase.FirebaseException e) {
                            String detail = e == null ? "" : String.valueOf(e.getMessage());
                            String code = e instanceof com.google.firebase.FirebaseException ? detail : "";
                            String lower = (detail + " " + code).toLowerCase(java.util.Locale.ROOT);
                            String message;
                            if (lower.contains("too-many-requests") || lower.contains("quota")) {
                                message = "Firebase has temporarily limited SMS requests. Please wait before trying again.";
                            } else if (lower.contains("billing") || lower.contains("sms region") || lower.contains("not allowed")) {
                                message = "SMS verification is not enabled for this destination in the Firebase project. Check Phone Authentication and the SMS region policy.";
                            } else if (lower.contains("app-not-authorized") || lower.contains("sha-1") || lower.contains("sha-256") || lower.contains("invalid-app-credential")) {
                                message = "Firebase has not authorised this Android app for phone verification. Check the app package name and SHA fingerprints in Firebase.";
                            } else if (lower.contains("network") || lower.contains("timeout")) {
                                message = "The phone verification request could not reach Firebase. Check your internet connection and try again.";
                            } else {
                                message = "Firebase could not start SMS verification (" + (detail.isEmpty() ? "unknown error" : detail) + "). Check Firebase Phone Authentication, Android app verification and SMS settings.";
                            }
                            send(callback, error(message));
                        }

                        @Override
                        public void onCodeSent(String verificationId, PhoneAuthProvider.ForceResendingToken token) {
                            pendingPhoneVerificationId = verificationId;
                            pendingPhoneResendToken = token;
                            JSONObject out = new JSONObject();
                            try {
                                out.put("ok", true);
                                out.put("message", "Verification code sent.");
                            } catch (Exception ignored) { }
                            send(callback, out);
                        }
                    })
                    .build();
            PhoneAuthProvider.verifyPhoneNumber(options);
        }

        @JavascriptInterface
        public void verifyTeacherPhoneCode(String code, String email, String password, String phoneNumber, String callback) {
            if (code == null || !code.matches("^[0-9]{6}$") ||
                    email == null || !email.trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") ||
                    password == null || password.length() < 6 ||
                    pendingPhoneVerificationId.isEmpty() ||
                    phoneNumber == null || !phoneNumber.equals(pendingTeacherPhone)) {
                send(callback, error("The verification session has expired or the details are incomplete. Request a new SMS code."));
                return;
            }
            PhoneAuthCredential credential = PhoneAuthProvider.getCredential(pendingPhoneVerificationId, code);
            firebaseAuth.createUserWithEmailAndPassword(email.trim(), password)
                    .addOnSuccessListener(authResult -> {
                        FirebaseUser user = authResult.getUser();
                        if (user == null) {
                            send(callback, error("The account could not be loaded after creation."));
                            return;
                        }
                        user.linkWithCredential(credential)
                                .addOnSuccessListener(linkResult -> {
                                    FirebaseUser verifiedUser = linkResult.getUser() == null ? user : linkResult.getUser();
                                    Map<String, Object> profile = new HashMap<>();
                                    profile.put("uid", verifiedUser.getUid());
                                    profile.put("email", verifiedUser.getEmail() == null ? "" : verifiedUser.getEmail());
                                    profile.put("phoneNumber", pendingTeacherPhone);
                                    profile.put("phoneVerified", true);
                                    profile.put("role", "teacher");
                                    profile.put("createdAt", System.currentTimeMillis());
                                    firestore.collection("users").document(verifiedUser.getUid()).set(profile)
                                            .addOnSuccessListener(unused -> {
                                                authPrefs.edit().putString("role", "teacher")
                                                        .putString("loginDisplay", verifiedUser.getEmail())
                                                        .putString("accountUid", verifiedUser.getUid()).apply();
                                                pendingPhoneVerificationId = "";
                                                pendingPhoneResendToken = null;
                                                pendingTeacherPhone = "";
                                                try {
                                                    JSONObject out = new JSONObject();
                                                    out.put("ok", true);
                                                    out.put("message", "Teacher account created and phone number verified.");
                                                    out.put("session", sessionJson(verifiedUser, "teacher", false));
                                                    send(callback, out);
                                                } catch (Exception e) {
                                                    send(callback, error("Account created. Please sign in again."));
                                                }
                                            })
                                            .addOnFailureListener(e -> {
                                                firebaseAuth.signOut();
                                                send(callback, error("Phone verified, but the teacher profile could not be saved. Please contact the administrator."));
                                            });
                                })
                                .addOnFailureListener(e -> {
                                    firebaseAuth.signOut();
                                    send(callback, error("The phone number could not be linked to this teacher account. Check whether it is already linked to another account."));
                                });
                    })
                    .addOnFailureListener(e -> send(callback, error(friendlyAuthError(e))));
        }

        @JavascriptInterface
        public void registerAccount(String loginId, String password, String requestedRole,
                                    String gender, String school, String age, String location, String stage, String studentEmail, String studentFullName, String teacherFullName, String callback) {
            if (loginId == null || password == null || requestedRole == null ||
                    gender == null || school == null ||
                    loginId.trim().isEmpty() || password.length() < 6 ||
                    gender.trim().isEmpty() || school.trim().isEmpty() ||
                    (!"student".equals(requestedRole) && !"teacher".equals(requestedRole))) {
                send(callback, error("Complete all required account details and use a password of at least 6 characters.")); return;
            }
            final String role = requestedRole;
            final String safeGender = gender.trim();
            final String safeSchool = school.trim();
            final String safeAge = age == null ? "" : age.trim();
            final String safeLocation = location == null ? "" : location.trim();
            final String safeStage = stage == null ? "" : stage.trim();
            final String safeStudentEmail = studentEmail == null ? "" : studentEmail.trim().toLowerCase(java.util.Locale.ROOT);
            final String safeStudentFullName = studentFullName == null ? "" : studentFullName.trim();
            final String safeTeacherFullName = teacherFullName == null ? "" : teacherFullName.trim();
            if ("student".equals(role) && safeStudentFullName.isEmpty()) { send(callback, error("Enter the student’s full name.")); return; }
            if (safeStudentFullName.length() > 120) { send(callback, error("Student full name must be 120 characters or fewer.")); return; }
            if ("teacher".equals(role) && safeTeacherFullName.isEmpty()) { send(callback, error("Enter the teacher’s full name.")); return; }
            if (safeTeacherFullName.length() > 120) { send(callback, error("Teacher full name must be 120 characters or fewer.")); return; }
            if ("student".equals(role) && !java.util.Arrays.asList("Basic 7", "Basic 8", "Basic 9").contains(safeStage)) {
                send(callback, error("Select a valid student stage: Basic 7, Basic 8 or Basic 9."));
                return;
            }
            if (safeLocation.length() > 120) {
                send(callback, error("Location must be 120 characters or fewer."));
                return;
            }
            final String username = "student".equals(role) ? loginId.trim().toLowerCase(java.util.Locale.ROOT) : "";
            final String authEmail = "student".equals(role) ? safeStudentEmail : loginId.trim();
            if ("student".equals(role) && (safeStudentEmail.isEmpty() || safeStudentEmail.endsWith("@students.snowquiz.app"))) { send(callback, error("Enter a personal email address you can access.")); return; }
            if ("student".equals(role) && !username.matches("^[a-z0-9._]{3,20}$")) { send(callback, error("Choose a username with 3–20 letters, numbers, dots or underscores.")); return; }
            if (authEmail == null || !authEmail.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) { send(callback, error("Enter a valid email address.")); return; }
            firebaseAuth.createUserWithEmailAndPassword(authEmail, password)
                .addOnSuccessListener(authResult -> {
                    FirebaseUser user = authResult.getUser();
                    if (user == null) { send(callback, error("Account was created but could not be loaded.")); return; }
                    Runnable saveProfile = () -> {
                        Map<String, Object> profile = new HashMap<>();
                        profile.put("uid", user.getUid());
                        profile.put("email", user.getEmail() == null ? "" : user.getEmail());
                        profile.put("role", role);
                        profile.put("gender", safeGender);
                        profile.put("school", safeSchool);
                        if ("student".equals(role)) profile.put("stage", safeStage);
                        if (!safeLocation.isEmpty()) profile.put("location", safeLocation);
                        if (!safeAge.isEmpty()) {
                            try {
                                int parsedAge = Integer.parseInt(safeAge);
                                if (parsedAge < 5 || parsedAge > 100) {
                                    firebaseAuth.signOut();
                                    send(callback, error("Enter a valid age between 5 and 100, or leave Age blank."));
                                    return;
                                }
                                profile.put("age", parsedAge);
                            } catch (NumberFormatException ex) {
                                firebaseAuth.signOut();
                                send(callback, error("Enter a valid whole-number age, or leave Age blank."));
                                return;
                            }
                        }
                        if ("student".equals(role)) { profile.put("username", username); profile.put("fullName", safeStudentFullName); }
                        if ("teacher".equals(role)) profile.put("fullName", safeTeacherFullName);
                        if ("teacher".equals(role)) profile.put("emailVerificationRequired", true);
                        profile.put("createdAt", System.currentTimeMillis());
                        firestore.collection("users").document(user.getUid()).set(profile)
                            .addOnSuccessListener(unused -> {
                                if ("teacher".equals(role)) {
                                    firebaseAuth.signOut();
                                    try {
                                        JSONObject out = new JSONObject();
                                        out.put("ok", true);
                                        out.put("message", "A verification link has been sent to " + user.getEmail() + ". Open it to verify your email, then return to the app and sign in.");
                                        send(callback, out);
                                    } catch (Exception e) { send(callback, error("Account created. Check your email to verify it, then sign in.")); }
                                } else {
                                    authPrefs.edit().putString("role", role).putString("loginDisplay", username).putString("authEmail", user.getEmail() == null ? "" : user.getEmail()).putString("accountUid", user.getUid()).apply();
                                    try {
                                        JSONObject out = new JSONObject();
                                        out.put("ok", true);
                                        out.put("message", "Student account created successfully.");
                                        out.put("session", sessionJson(user, role, false));
                                        send(callback, out);
                                    } catch (Exception e) { send(callback, error("Account created. Please sign in again.")); }
                                }
                            })
                            .addOnFailureListener(e -> {
                                firebaseAuth.signOut();
                                send(callback, error("Account was created, but its profile could not be saved. Please contact support."));
                            });
                    };
                    if ("teacher".equals(role) || "student".equals(role)) {
                        user.sendEmailVerification()
                            .addOnSuccessListener(unused -> saveProfile.run())
                            .addOnFailureListener(e -> {
                                firebaseAuth.signOut();
                                send(callback, error("Your account was created, but the email verification message could not be sent. Check the email address and try again."));
                            });
                    } else {
                        saveProfile.run();
                    }
                })
                .addOnFailureListener(e -> send(callback, error(friendlyAuthError(e))));
        }


        @JavascriptInterface
        public void getStudentStage(String callback) {
            FirebaseUser user = firebaseAuth.getCurrentUser();
            if (user == null || !"student".equals(authPrefs.getString("role", ""))) {
                send(callback, error("Please sign in with your student account.")); return;
            }
            if (!isNetworkAvailable()) { send(callback, error("Connect to the internet to check your class.")); return; }
            firestore.collection("users").document(user.getUid()).get()
                .addOnSuccessListener(doc -> {
                    String stage = doc.exists() && doc.getString("stage") != null ? doc.getString("stage") : "";
                    JSONObject out = new JSONObject();
                    try { out.put("ok", true); out.put("stage", stage); } catch (Exception ignored) { }
                    send(callback, out);
                })
                .addOnFailureListener(e -> send(callback, error("Could not check your class. Please try again.")));
        }

        @JavascriptInterface
        public void updateStudentStage(String requestedStage, String callback) {
            FirebaseUser user = firebaseAuth.getCurrentUser();
            String role = authPrefs.getString("role", "");
            String stage = requestedStage == null ? "" : requestedStage.trim();
            if (user == null || !"student".equals(role)) { send(callback, error("Please sign in with your student account.")); return; }
            if (!java.util.Arrays.asList("Basic 7", "Basic 8", "Basic 9").contains(stage)) { send(callback, error("Choose Basic 7, Basic 8 or Basic 9.")); return; }
            if (!isNetworkAvailable()) { send(callback, error("Connect to the internet to save your class.")); return; }
            firestore.collection("users").document(user.getUid())
                .update("stage", stage, "stageUpdatedAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
                .addOnSuccessListener(unused -> {
                    JSONObject out = new JSONObject();
                    try { out.put("ok", true); out.put("stage", stage); out.put("message", "Your class has been saved successfully."); } catch (Exception ignored) { }
                    send(callback, out);
                })
                .addOnFailureListener(e -> send(callback, error("Could not save your class. Please contact Sir Snow if this continues.")));
        }

        @JavascriptInterface
        public void submitEmailUpdateRequest(String requestedEmail, String callback) {
            FirebaseUser user = firebaseAuth.getCurrentUser();
            String role = authPrefs.getString("role", "");
            String email = requestedEmail == null ? "" : requestedEmail.trim().toLowerCase(java.util.Locale.ROOT);
            if (user == null || (!"student".equals(role) && !"teacher".equals(role))) {
                send(callback, error("Please sign in with your student or teacher account first."));
                return;
            }
            if (!email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || email.length() > 120) {
                send(callback, error("Enter a valid email address."));
                return;
            }
            if (!isNetworkAvailable()) {
                send(callback, error("Connect to the internet to submit your email address."));
                return;
            }
            firestore.collection("emailUpdateRequests")
                .whereEqualTo("ownerUid", user.getUid()).get()
                .addOnSuccessListener(existing -> {
                    boolean hasPending = false;
                    for (com.google.firebase.firestore.DocumentSnapshot item : existing.getDocuments()) {
                        if ("pending".equals(item.getString("status"))) { hasPending = true; break; }
                    }
                    if (hasPending) {
                        send(callback, error("You already have a pending email update request. Please wait for the administrator."));
                        return;
                    }
                    Map<String, Object> request = new HashMap<>();
                    request.put("ownerUid", user.getUid());
                    request.put("role", role);
                    request.put("requestedEmail", email);
                    request.put("status", "pending");
                    request.put("createdAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                    firestore.collection("emailUpdateRequests").add(request)
                        .addOnSuccessListener(ref -> {
                            JSONObject out = new JSONObject();
                            try { out.put("ok", true); out.put("message", "Your email address request has been sent to the administrator. It will be saved as a contact email after review. It is not yet verified for password recovery."); } catch (Exception ignored) { }
                            send(callback, out);
                        })
                        .addOnFailureListener(e -> send(callback, error("Could not submit your request. Please check the latest Firestore rules and your internet connection.")));
                })
                .addOnFailureListener(e -> send(callback, error("Could not check your previous requests. Please try again.")));
        }

        @JavascriptInterface
        public void getAdminEmailUpdateRequests(String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (current == null || current.getEmail() == null ||
                    !"charlestoh1@gmail.com".equalsIgnoreCase(current.getEmail()) || !current.isEmailVerified()) {
                send(callback, error("Verified administrator access is required."));
                return;
            }
            firestore.collection("emailUpdateRequests").get()
                .addOnSuccessListener(snapshot -> {
                    try {
                        org.json.JSONArray rows = new org.json.JSONArray();
                        for (com.google.firebase.firestore.DocumentSnapshot doc : snapshot.getDocuments()) {
                            JSONObject row = new JSONObject();
                            row.put("id", doc.getId());
                            row.put("uid", doc.getString("ownerUid") == null ? "" : doc.getString("ownerUid"));
                            row.put("role", doc.getString("role") == null ? "" : doc.getString("role"));
                            row.put("email", doc.getString("requestedEmail") == null ? "" : doc.getString("requestedEmail"));
                            row.put("status", doc.getString("status") == null ? "pending" : doc.getString("status"));
                            rows.put(row);
                        }
                        JSONObject out = new JSONObject();
                        out.put("ok", true);
                        out.put("requests", rows);
                        send(callback, out);
                    } catch (Exception e) { send(callback, error("Could not prepare email update requests.")); }
                })
                .addOnFailureListener(e -> send(callback, error("Could not read email update requests. Check the latest Firestore rules.")));
        }

        @JavascriptInterface
        public void handleAdminEmailUpdateRequest(String requestId, String action, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (current == null || current.getEmail() == null ||
                    !"charlestoh1@gmail.com".equalsIgnoreCase(current.getEmail()) || !current.isEmailVerified()) {
                send(callback, error("Verified administrator access is required."));
                return;
            }
            if (requestId == null || requestId.trim().isEmpty() ||
                    !("approve".equals(action) || "decline".equals(action))) {
                send(callback, error("Invalid email update action."));
                return;
            }
            com.google.firebase.firestore.DocumentReference requestRef =
                    firestore.collection("emailUpdateRequests").document(requestId.trim());
            requestRef.get().addOnSuccessListener(request -> {
                if (!request.exists() || !"pending".equals(request.getString("status"))) {
                    send(callback, error("This email update request is no longer pending."));
                    return;
                }
                String uid = request.getString("ownerUid");
                String email = request.getString("requestedEmail");
                String role = request.getString("role");
                if (uid == null || uid.trim().isEmpty() ||
                        (!"student".equals(role) && !"teacher".equals(role)) ||
                        email == null || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                    send(callback, error("The request contains incomplete account details."));
                    return;
                }
                if ("decline".equals(action)) {
                    requestRef.update("status", "declined",
                            "reviewedAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
                        .addOnSuccessListener(done -> {
                            JSONObject out = new JSONObject();
                            try { out.put("ok", true); out.put("message", "Email address request declined."); } catch (Exception ignored) { }
                            send(callback, out);
                        })
                        .addOnFailureListener(e -> send(callback, error("Could not update the request.")));
                    return;
                }
                Map<String, Object> profileUpdate = new HashMap<>();
                profileUpdate.put("contactEmail", email);
                profileUpdate.put("contactEmailStatus", "admin_approved_unverified");
                profileUpdate.put("contactEmailUpdatedAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                firestore.collection("users").document(uid).update(profileUpdate)
                    .addOnSuccessListener(done -> requestRef.update("status", "approved_unverified",
                            "reviewedAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
                        .addOnSuccessListener(updated -> {
                            JSONObject out = new JSONObject();
                            try { out.put("ok", true); out.put("message", "Contact email saved to the account. It is marked unverified and must not yet be used for password recovery."); } catch (Exception ignored) { }
                            send(callback, out);
                        })
                        .addOnFailureListener(e -> send(callback, error("The contact email was saved, but the request status could not be updated. Refresh the admin dashboard."))))
                    .addOnFailureListener(e -> send(callback, error("Could not save the contact email. Confirm that the account still exists.")));
            }).addOnFailureListener(e -> send(callback, error("Could not read the email update request.")));
        }

        @JavascriptInterface
        public void submitPasswordRecoveryRequest(String role, String fullName, String username, String phone, String school, String classLevel, String message, String callback) {
            String safeRole = role == null ? "" : role.trim().toLowerCase();
            String safeName = fullName == null ? "" : fullName.trim();
            String safeUsername = username == null ? "" : username.trim();
            String safePhone = phone == null ? "" : phone.trim();
            String safeSchool = school == null ? "" : school.trim();
            String safeClass = classLevel == null ? "" : classLevel.trim();
            String safeMessage = message == null ? "" : message.trim();
            boolean validRole = "student".equals(safeRole) || "teacher".equals(safeRole);
            boolean validIdentifier = "student".equals(safeRole)
                    ? !safeUsername.isEmpty()
                    : safeUsername.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$");
            boolean isStudent = "student".equals(safeRole);
            // Teacher recovery uses the registered email address; phone, school,
            // and class details are not required by the recovery form.
            boolean validPhone = safePhone.length() <= 25;
            if (!validRole || safeName.isEmpty() || safeName.length() > 120 ||
                    !validIdentifier || safeUsername.length() > 120 ||
                    !validPhone || safeMessage.length() > 500) {
                send(callback, error("Please complete the required recovery details."));
                return;
            }
            Map<String, Object> request = new HashMap<>();
            request.put("role", safeRole);
            request.put("fullName", safeName);
            request.put("username", "student".equals(safeRole) ? safeUsername : "");
            request.put("email", "teacher".equals(safeRole) ? safeUsername : "");
            request.put("phone", safePhone);
            request.put("school", safeSchool);
            request.put("classLevel", safeClass);
            request.put("message", safeMessage);
            request.put("status", "pending");
            request.put("createdAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
            request.put("source", "app");
            firestore.collection("passwordResetRequests").add(request)
                .addOnSuccessListener(ref -> {
                    if ("teacher".equals(safeRole)) {
                        firebaseAuth.sendPasswordResetEmail(safeUsername)
                            .addOnSuccessListener(unused -> {
                                JSONObject out = new JSONObject();
                                try { out.put("ok", true); out.put("message", "A password-reset link has been sent to your registered teacher email address. Check your inbox and spam folder."); } catch (Exception ignored) { }
                                send(callback, out);
                            })
                            .addOnFailureListener(e -> {
                                JSONObject out = new JSONObject();
                                try { out.put("ok", true); out.put("message", "Your request was recorded, but the reset email could not be sent. The administrator can assist you."); } catch (Exception ignored) { }
                                send(callback, out);
                            });
                    } else {
                        JSONObject out = new JSONObject();
                        try { out.put("ok", true); out.put("message", "Your request has been sent to the administrator. Please wait for assistance."); } catch (Exception ignored) { }
                        send(callback, out);
                    }
                })
                .addOnFailureListener(e -> send(callback, error("Could not submit your request. Please check your internet connection or try again later.")));
        }

        @JavascriptInterface
        public void sendPasswordReset(String email, String callback) {
            if (email == null || !email.trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                send(callback, error("Enter the email address linked to your teacher account."));
                return;
            }
            firebaseAuth.sendPasswordResetEmail(email.trim())
                .addOnSuccessListener(unused -> {
                    JSONObject out = new JSONObject();
                    try {
                        out.put("ok", true);
                        out.put("message", "Password reset email sent. Check your inbox and spam folder.");
                    } catch (Exception ignored) { }
                    send(callback, out);
                })
                .addOnFailureListener(e -> send(callback, error(friendlyAuthError(e))));
        }

        @JavascriptInterface
        public void submitLeaderboardResult(String displayName, String className, int points,
                                             int totalQuestions, int percent, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (current == null || !"student".equals(authPrefs.getString("role", ""))) {
                send(callback, error("Please sign in with a student account to submit a leaderboard result."));
                return;
            }
            if (displayName == null || displayName.trim().isEmpty() || displayName.length() > 80 ||
                    className == null || className.length() > 30 || totalQuestions < 1 ||
                    totalQuestions > 100 || points < 0 || points > totalQuestions ||
                    percent < 0 || percent > 100) {
                send(callback, error("The quiz result contains invalid leaderboard information."));
                return;
            }
            final String uid = current.getUid();
            final String safeName = displayName.trim();
            final String safeClass = className.trim();
            final int safePoints = points;
            final int safePercent = percent;
            com.google.firebase.firestore.DocumentReference ref = firestore.collection("leaderboard").document(uid);
            firestore.runTransaction(transaction -> {
                com.google.firebase.firestore.DocumentSnapshot previous = transaction.get(ref);
                long oldPoints = previous.exists() && previous.getLong("totalPoints") != null
                        ? previous.getLong("totalPoints") : 0L;
                long oldQuizzes = previous.exists() && previous.getLong("quizzesCompleted") != null
                        ? previous.getLong("quizzesCompleted") : 0L;
                long oldScoreTotal = previous.exists() && previous.getLong("scoreTotal") != null
                        ? previous.getLong("scoreTotal") : 0L;
                long nextQuizzes = oldQuizzes + 1L;
                long nextScoreTotal = oldScoreTotal + safePercent;
                Map<String, Object> entry = new HashMap<>();
                entry.put("ownerUid", uid);
                entry.put("displayName", safeName);
                entry.put("className", safeClass);
                entry.put("totalPoints", oldPoints + safePoints);
                entry.put("quizzesCompleted", nextQuizzes);
                entry.put("scoreTotal", nextScoreTotal);
                entry.put("averageScore", Math.round((double) nextScoreTotal / (double) nextQuizzes));
                entry.put("updatedAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                transaction.set(ref, entry);
                return null;
            }).addOnSuccessListener(unused -> {
                JSONObject out = new JSONObject();
                try { out.put("ok", true); out.put("message", "Quiz result added to the leaderboard."); }
                catch (Exception ignored) { }
                send(callback, out);
            }).addOnFailureListener(e ->
                send(callback, error("Could not update the leaderboard. Check your internet connection and the latest Firestore rules.")));
        }

        @JavascriptInterface
        public void getLeaderboard(String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (current == null) {
                send(callback, error("Please sign in to view the student leaderboard."));
                return;
            }
            firestore.collection("leaderboard")
                .orderBy("totalPoints", com.google.firebase.firestore.Query.Direction.DESCENDING)
                .limit(100)
                .get()
                .addOnSuccessListener(snapshot -> {
                    try {
                        org.json.JSONArray entries = new org.json.JSONArray();
                        for (com.google.firebase.firestore.DocumentSnapshot doc : snapshot.getDocuments()) {
                            JSONObject row = new JSONObject();
                            row.put("displayName", doc.getString("displayName") == null ? "Student" : doc.getString("displayName"));
                            row.put("className", doc.getString("className") == null ? "" : doc.getString("className"));
                            row.put("totalPoints", doc.getLong("totalPoints") == null ? 0L : doc.getLong("totalPoints"));
                            row.put("quizzesCompleted", doc.getLong("quizzesCompleted") == null ? 0L : doc.getLong("quizzesCompleted"));
                            row.put("averageScore", doc.getLong("averageScore") == null ? 0L : doc.getLong("averageScore"));
                            entries.put(row);
                        }
                        JSONObject out = new JSONObject();
                        out.put("ok", true);
                        out.put("entries", entries);
                        send(callback, out);
                    } catch (Exception e) {
                        send(callback, error("Could not prepare leaderboard information."));
                    }
                })
                .addOnFailureListener(e ->
                    send(callback, error("Could not load the leaderboard. Please check your internet connection and Firestore rules.")));
        }


        private boolean isVerifiedAdmin(FirebaseUser user) {
            return user != null && user.getEmail() != null
                    && "charlestoh1@gmail.com".equalsIgnoreCase(user.getEmail())
                    && user.isEmailVerified()
                    && "admin".equals(authPrefs.getString("role", ""));
        }

        private boolean isStudent(FirebaseUser user) {
            return user != null && "student".equals(authPrefs.getString("role", ""));
        }

        private String safeChatText(String value) {
            if (value == null) return "";
            String clean = value.trim();
            return clean;
        }

        private void addChatMessageJson(org.json.JSONArray rows,
                                        com.google.firebase.firestore.DocumentSnapshot doc) throws Exception {
            addChatMessageJson(rows, doc, "Student");
        }

        private void addChatMessageJson(org.json.JSONArray rows,
                                        com.google.firebase.firestore.DocumentSnapshot doc,
                                        String fallbackStudentName) throws Exception {
            JSONObject row = new JSONObject();
            row.put("id", doc.getId());
            row.put("senderUid", doc.getString("senderUid") == null ? "" : doc.getString("senderUid"));
            row.put("senderRole", doc.getString("senderRole") == null ? "" : doc.getString("senderRole"));
            String storedName = doc.getString("senderName");
            if (storedName == null || storedName.trim().isEmpty() || "Student".equalsIgnoreCase(storedName.trim())) {
                storedName = fallbackStudentName;
            }
            row.put("senderName", storedName == null || storedName.trim().isEmpty() ? "Student" : storedName.trim());
            row.put("text", doc.getString("text") == null ? "" : doc.getString("text"));
            Object created = doc.get("createdAt");
            if (created instanceof com.google.firebase.Timestamp) {
                row.put("createdAt", ((com.google.firebase.Timestamp) created).toDate().getTime());
            } else if (created instanceof Number) {
                row.put("createdAt", ((Number) created).longValue());
            } else {
                row.put("createdAt", 0);
            }
            rows.put(row);
        }

        @JavascriptInterface
        public void sendClassChatMessage(String message, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            String clean = safeChatText(message);
            if (!isStudent(current) || clean.isEmpty()) {
                send(callback, error("Sign in as a student and enter a message first."));
                return;
            }
            if (clean.length() > 500) {
                send(callback, error("Messages must be 500 characters or fewer."));
                return;
            }
            firestore.collection("users").document(current.getUid()).get()
                .addOnSuccessListener(profile -> {
                    String stage = profile.getString("stage");
                    String name = profile.getString("fullName");
                    if (!profile.exists() || !"student".equals(profile.getString("role"))
                            || stage == null || !stage.matches("Basic [789]")) {
                        send(callback, error("Your student class could not be verified. Please contact the administrator."));
                        return;
                    }
                    Map<String, Object> row = new HashMap<>();
                    row.put("className", stage);
                    row.put("senderUid", current.getUid());
                    row.put("senderRole", "student");
                    row.put("senderName", name == null || name.trim().isEmpty() ? "Student" : name.trim());
                    row.put("text", clean);
                    row.put("createdAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                    firestore.collection("classChatMessages").add(row)
                        .addOnSuccessListener(ref -> {
                            JSONObject out = new JSONObject();
                            try { out.put("ok", true); } catch (Exception ignored) { }
                            send(callback, out);
                        })
                        .addOnFailureListener(e -> send(callback, error("Message not sent. Check your internet connection and the latest Firestore rules.")));
                })
                .addOnFailureListener(e -> send(callback, error("Could not verify your student account. Please try again.")));
        }

        @JavascriptInterface
        public void getClassChatMessages(String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (!isStudent(current)) {
                send(callback, error("Student sign-in is required to open the class chat."));
                return;
            }
            firestore.collection("users").document(current.getUid()).get()
                .addOnSuccessListener(profile -> {
                    String stage = profile.getString("stage");
                    if (!profile.exists() || !"student".equals(profile.getString("role"))
                            || stage == null || !stage.matches("Basic [789]")) {
                        send(callback, error("Your student class could not be verified."));
                        return;
                    }
                    firestore.collection("classChatMessages").whereEqualTo("className", stage).get()
                        .addOnSuccessListener(snapshot -> {
                            try {
                                java.util.ArrayList<com.google.firebase.firestore.DocumentSnapshot> docs =
                                        new java.util.ArrayList<>(snapshot.getDocuments());
                                java.util.Collections.sort(docs, (a, b) -> {
                                    Object av = a.get("createdAt"), bv = b.get("createdAt");
                                    long at = av instanceof com.google.firebase.Timestamp ? ((com.google.firebase.Timestamp) av).toDate().getTime() : 0L;
                                    long bt = bv instanceof com.google.firebase.Timestamp ? ((com.google.firebase.Timestamp) bv).toDate().getTime() : 0L;
                                    return Long.compare(bt, at);
                                });
                                org.json.JSONArray rows = new org.json.JSONArray();
                                if (docs.size() > 100) docs.subList(100, docs.size()).clear();
                                java.util.Collections.reverse(docs);
                                for (com.google.firebase.firestore.DocumentSnapshot doc : docs) addChatMessageJson(rows, doc);
                                JSONObject out = new JSONObject();
                                out.put("ok", true); out.put("className", stage); out.put("messages", rows);
                                send(callback, out);
                            } catch (Exception e) { send(callback, error("Could not prepare class chat messages.")); }
                        })
                        .addOnFailureListener(e -> send(callback, error("Could not load your class chat. Check the latest Firestore rules.")));
                })
                .addOnFailureListener(e -> send(callback, error("Could not verify your student class.")));
        }

        @JavascriptInterface
        public void sendAdminChatMessage(String message, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            String clean = safeChatText(message);
            if (!isStudent(current) || clean.isEmpty()) {
                send(callback, error("Sign in as a student and enter a message first."));
                return;
            }
            if (clean.length() > 500) {
                send(callback, error("Messages must be 500 characters or fewer."));
                return;
            }
            firestore.collection("users").document(current.getUid()).get()
                .addOnSuccessListener(profile -> {
                    String name = profile.getString("fullName");
                    String stage = profile.getString("stage");
                    if (!profile.exists() || !"student".equals(profile.getString("role"))) {
                        send(callback, error("Your student account could not be verified."));
                        return;
                    }
                    String safeName = name == null || name.trim().isEmpty() ? "Student" : name.trim();
                    String safeStage = stage == null ? "" : stage;
                    com.google.firebase.firestore.DocumentReference thread =
                            firestore.collection("adminChats").document(current.getUid());
                    Map<String, Object> summary = new HashMap<>();
                    summary.put("ownerUid", current.getUid());
                    summary.put("studentName", safeName);
                    summary.put("className", safeStage);
                    summary.put("lastMessage", clean);
                    summary.put("updatedAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                    thread.set(summary, com.google.firebase.firestore.SetOptions.merge())
                        .addOnSuccessListener(unused -> {
                            Map<String, Object> row = new HashMap<>();
                            row.put("ownerUid", current.getUid());
                            row.put("senderUid", current.getUid());
                            row.put("senderRole", "student");
                            row.put("senderName", safeName);
                            row.put("text", clean);
                            row.put("createdAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                            thread.collection("messages").add(row)
                                .addOnSuccessListener(ref -> {
                                    JSONObject out = new JSONObject();
                                    try { out.put("ok", true); } catch (Exception ignored) { }
                                    send(callback, out);
                                })
                                .addOnFailureListener(e -> send(callback, error("Your message could not be sent to the administrator.")));
                        })
                        .addOnFailureListener(e -> send(callback, error("Could not open your private chat with the administrator.")));
                })
                .addOnFailureListener(e -> send(callback, error("Could not verify your student account.")));
        }

        @JavascriptInterface
        public void getAdminChatMessages(String studentUid, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (current == null || (!isStudent(current) && !isVerifiedAdmin(current))) {
                send(callback, error("Sign in to open this conversation."));
                return;
            }
            String targetUid = isVerifiedAdmin(current) ? (studentUid == null ? "" : studentUid.trim()) : current.getUid();
            if (targetUid.isEmpty() || (!isVerifiedAdmin(current) && !targetUid.equals(current.getUid()))) {
                send(callback, error("You can only view your own private conversation."));
                return;
            }
            firestore.collection("users").document(targetUid).get()
                .addOnSuccessListener(profile -> {
                    String fallbackName = profile.getString("fullName");
                    if (fallbackName == null || fallbackName.trim().isEmpty()) fallbackName = "Student";
                    final String studentName = fallbackName.trim();
                    firestore.collection("adminChats").document(targetUid).collection("messages")
                        .orderBy("createdAt", com.google.firebase.firestore.Query.Direction.ASCENDING).limit(100).get()
                        .addOnSuccessListener(snapshot -> {
                            try {
                                org.json.JSONArray rows = new org.json.JSONArray();
                                for (com.google.firebase.firestore.DocumentSnapshot doc : snapshot.getDocuments()) {
                                    addChatMessageJson(rows, doc, studentName);
                                }
                                JSONObject out = new JSONObject();
                                out.put("ok", true); out.put("messages", rows); out.put("studentUid", targetUid);
                                out.put("studentName", studentName);
                                send(callback, out);
                            } catch (Exception e) { send(callback, error("Could not prepare private chat messages.")); }
                        })
                        .addOnFailureListener(e -> send(callback, error("Could not load the private chat. Check your internet connection and Firestore rules.")));
                })
                .addOnFailureListener(e -> send(callback, error("Could not load the student's registered name.")));
        }

        @JavascriptInterface
        public void getAdminChatThreads(String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (!isVerifiedAdmin(current)) {
                send(callback, error("Verified administrator access is required."));
                return;
            }
            firestore.collection("adminChats").orderBy("updatedAt", com.google.firebase.firestore.Query.Direction.DESCENDING).limit(100).get()
                .addOnSuccessListener(snapshot -> {
                    try {
                        java.util.List<com.google.firebase.firestore.DocumentSnapshot> docs = snapshot.getDocuments();
                        org.json.JSONArray rows = new org.json.JSONArray();
                        if (docs.isEmpty()) {
                            JSONObject out = new JSONObject(); out.put("ok", true); out.put("threads", rows);
                            send(callback, out);
                            return;
                        }
                        final int[] completed = {0};
                        for (com.google.firebase.firestore.DocumentSnapshot doc : docs) {
                            JSONObject row = new JSONObject();
                            row.put("uid", doc.getId());
                            row.put("studentName", doc.getString("studentName") == null ? "Student" : doc.getString("studentName"));
                            row.put("className", doc.getString("className") == null ? "" : doc.getString("className"));
                            row.put("lastMessage", doc.getString("lastMessage") == null ? "" : doc.getString("lastMessage"));
                            Object updated = doc.get("updatedAt");
                            row.put("updatedAt", updated instanceof com.google.firebase.Timestamp ? ((com.google.firebase.Timestamp) updated).toDate().getTime() : 0);
                            rows.put(row);
                            firestore.collection("users").document(doc.getId()).get()
                                .addOnSuccessListener(profile -> {
                                    String registeredName = profile.getString("fullName");
                                    if (registeredName != null && !registeredName.trim().isEmpty()) {
                                        try { row.put("studentName", registeredName.trim()); } catch (Exception ignored) { }
                                    }
                                    String registeredStage = profile.getString("stage");
                                    if (registeredStage != null && !registeredStage.trim().isEmpty()) {
                                        try { row.put("className", registeredStage.trim()); } catch (Exception ignored) { }
                                    }
                                    finishAdminChatThreads(rows, docs.size(), completed, callback);
                                })
                                .addOnFailureListener(e -> finishAdminChatThreads(rows, docs.size(), completed, callback));
                        }
                    } catch (Exception e) { send(callback, error("Could not prepare administrator chat inbox.")); }
                })
                .addOnFailureListener(e -> send(callback, error("Could not load student conversations. Check the latest Firestore rules.")));
        }

        private void finishAdminChatThreads(org.json.JSONArray rows, int expected,
                                            int[] completed, String callback) {
            completed[0]++;
            if (completed[0] == expected) {
                try {
                    JSONObject out = new JSONObject(); out.put("ok", true); out.put("threads", rows);
                    send(callback, out);
                } catch (Exception e) { send(callback, error("Could not prepare administrator chat inbox.")); }
            }
        }

        @JavascriptInterface
        public void sendAdminChatReply(String studentUid, String message, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            String clean = safeChatText(message);
            String targetUid = studentUid == null ? "" : studentUid.trim();
            if (!isVerifiedAdmin(current) || targetUid.isEmpty() || clean.isEmpty() || clean.length() > 500) {
                send(callback, error("Administrator access and a message of 1–500 characters are required."));
                return;
            }
            com.google.firebase.firestore.DocumentReference thread = firestore.collection("adminChats").document(targetUid);
            thread.get().addOnSuccessListener(parent -> {
                if (!parent.exists() || !targetUid.equals(parent.getString("ownerUid"))) {
                    send(callback, error("This student conversation was not found."));
                    return;
                }
                Map<String, Object> summary = new HashMap<>();
                summary.put("lastMessage", clean);
                summary.put("updatedAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                thread.update(summary).addOnSuccessListener(unused -> {
                    Map<String, Object> row = new HashMap<>();
                    row.put("ownerUid", targetUid);
                    row.put("senderUid", current.getUid());
                    row.put("senderRole", "admin");
                    row.put("senderName", "Sir Snow");
                    row.put("text", clean);
                    row.put("createdAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                    thread.collection("messages").add(row)
                        .addOnSuccessListener(ref -> {
                            JSONObject out = new JSONObject(); try { out.put("ok", true); } catch (Exception ignored) { }
                            send(callback, out);
                        })
                        .addOnFailureListener(e -> send(callback, error("Your reply could not be sent.")));
                }).addOnFailureListener(e -> send(callback, error("Could not update the student conversation.")));
            }).addOnFailureListener(e -> send(callback, error("Could not open the student conversation.")));
        }

        @JavascriptInterface
        public void deleteClassChatMessage(String messageId, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (!isVerifiedAdmin(current) || messageId == null || !messageId.matches("[A-Za-z0-9_-]{1,150}")) {
                send(callback, error("Verified administrator access is required to remove a message."));
                return;
            }
            firestore.collection("classChatMessages").document(messageId).delete()
                .addOnSuccessListener(unused -> {
                    JSONObject out = new JSONObject(); try { out.put("ok", true); out.put("message", "Message removed."); } catch (Exception ignored) { }
                    send(callback, out);
                })
                .addOnFailureListener(e -> send(callback, error("Could not remove this message. Check the latest Firestore rules.")));
        }


        @JavascriptInterface
        public void reportClassChatMessage(String messageId, String reason, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            String cleanReason = reason == null ? "" : reason.trim();
            if (!isStudent(current) || messageId == null || !messageId.matches("[A-Za-z0-9_-]{1,150}")
                    || cleanReason.isEmpty() || cleanReason.length() > 300) {
                send(callback, error("Choose a message and provide a short reason for reporting it."));
                return;
            }
            firestore.collection("users").document(current.getUid()).get().addOnSuccessListener(profile -> {
                String stage = profile.getString("stage");
                String name = profile.getString("fullName");
                if (!profile.exists() || !"student".equals(profile.getString("role"))
                        || stage == null || !stage.matches("Basic [789]")) {
                    send(callback, error("Your student class could not be verified."));
                    return;
                }
                com.google.firebase.firestore.DocumentReference messageRef = firestore.collection("classChatMessages").document(messageId);
                messageRef.get().addOnSuccessListener(message -> {
                    if (!message.exists() || !stage.equals(message.getString("className"))) {
                        send(callback, error("That message is not available in your class chat."));
                        return;
                    }
                    Map<String, Object> report = new HashMap<>();
                    report.put("reporterUid", current.getUid());
                    report.put("reporterName", name == null ? "Student" : name);
                    report.put("messageId", messageId);
                    report.put("className", stage);
                    report.put("messageText", message.getString("text") == null ? "" : message.getString("text"));
                    report.put("messageSender", message.getString("senderName") == null ? "Student" : message.getString("senderName"));
                    report.put("reason", cleanReason);
                    report.put("status", "pending");
                    report.put("createdAt", com.google.firebase.firestore.FieldValue.serverTimestamp());
                    firestore.collection("chatReports").add(report)
                        .addOnSuccessListener(ref -> {
                            JSONObject out = new JSONObject(); try { out.put("ok", true); out.put("message", "Report sent to the administrator."); } catch (Exception ignored) { }
                            send(callback, out);
                        })
                        .addOnFailureListener(e -> send(callback, error("Could not send the report. Check the latest Firestore rules.")));
                }).addOnFailureListener(e -> send(callback, error("Could not check the reported message.")));
            }).addOnFailureListener(e -> send(callback, error("Could not verify your student account.")));
        }

        @JavascriptInterface
        public void getChatReports(String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (!isVerifiedAdmin(current)) {
                send(callback, error("Verified administrator access is required."));
                return;
            }
            firestore.collection("chatReports").whereEqualTo("status", "pending").limit(100).get()
                .addOnSuccessListener(snapshot -> {
                    try {
                        org.json.JSONArray rows = new org.json.JSONArray();
                        for (com.google.firebase.firestore.DocumentSnapshot doc : snapshot.getDocuments()) {
                            JSONObject row = new JSONObject();
                            row.put("id", doc.getId());
                            row.put("messageId", doc.getString("messageId") == null ? "" : doc.getString("messageId"));
                            row.put("className", doc.getString("className") == null ? "" : doc.getString("className"));
                            row.put("reporterName", doc.getString("reporterName") == null ? "Student" : doc.getString("reporterName"));
                            row.put("messageSender", doc.getString("messageSender") == null ? "Student" : doc.getString("messageSender"));
                            row.put("messageText", doc.getString("messageText") == null ? "" : doc.getString("messageText"));
                            row.put("reason", doc.getString("reason") == null ? "" : doc.getString("reason"));
                            rows.put(row);
                        }
                        JSONObject out = new JSONObject(); out.put("ok", true); out.put("reports", rows);
                        send(callback, out);
                    } catch (Exception e) { send(callback, error("Could not prepare chat reports.")); }
                })
                .addOnFailureListener(e -> send(callback, error("Could not load chat reports. Check the latest Firestore rules.")));
        }

        @JavascriptInterface
        public void resolveChatReport(String reportId, String messageId, boolean removeMessage, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (!isVerifiedAdmin(current) || reportId == null || !reportId.matches("[A-Za-z0-9_-]{1,150}")) {
                send(callback, error("Verified administrator access is required."));
                return;
            }
            com.google.firebase.firestore.DocumentReference reportRef = firestore.collection("chatReports").document(reportId);
            Runnable resolve = () -> reportRef.update("status", "resolved",
                    "resolvedAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
                .addOnSuccessListener(unused -> {
                    JSONObject out = new JSONObject(); try { out.put("ok", true); out.put("message", "Report reviewed."); } catch (Exception ignored) { }
                    send(callback, out);
                })
                .addOnFailureListener(e -> send(callback, error("Could not update the report status.")));
            if (!removeMessage) { resolve.run(); return; }
            if (messageId == null || !messageId.matches("[A-Za-z0-9_-]{1,150}")) {
                send(callback, error("The reported message could not be identified."));
                return;
            }
            firestore.collection("classChatMessages").document(messageId).delete()
                .addOnSuccessListener(unused -> resolve.run())
                .addOnFailureListener(e -> send(callback, error("Could not remove the reported message.")));
        }

        @JavascriptInterface
        public void getAdminDashboard(String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (current == null || current.getEmail() == null ||
                    !"charlestoh1@gmail.com".equalsIgnoreCase(current.getEmail()) || !current.isEmailVerified()) {
                send(callback, error("Verified administrator access is required."));
                return;
            }
            final java.util.ArrayList<JSONObject> userRows = new java.util.ArrayList<>();
            final java.util.ArrayList<JSONObject> requestRows = new java.util.ArrayList<>();
            final int[] completed = {0};
            final boolean[] failed = {false};
            final String[] failureMessage = {"Unable to load dashboard information."};
            Runnable finish = () -> {
                completed[0]++;
                if (completed[0] == 2) {
                    if (failed[0]) { send(callback, error(failureMessage[0])); return; }
                    try {
                        org.json.JSONArray users = new org.json.JSONArray();
                        for (JSONObject row : userRows) users.put(row);
                        org.json.JSONArray requests = new org.json.JSONArray();
                        for (JSONObject row : requestRows) requests.put(row);
                        JSONObject out = new JSONObject();
                        out.put("ok", true); out.put("users", users); out.put("requests", requests);
                        send(callback, out);
                    } catch (Exception e) { send(callback, error("Could not prepare dashboard data.")); }
                }
            };
            firestore.collection("users").get()
                .addOnSuccessListener(snapshot -> {
                    for (com.google.firebase.firestore.DocumentSnapshot doc : snapshot.getDocuments()) {
                        String role = doc.getString("role");
                        if (!"student".equals(role) && !"teacher".equals(role)) continue;
                        JSONObject row = new JSONObject();
                        try {
                            row.put("uid", doc.getId());
                            row.put("role", role);
                            row.put("email", doc.getString("email") == null ? "" : doc.getString("email"));
                            row.put("username", doc.getString("username") == null ? "" : doc.getString("username"));
                            row.put("fullName", doc.getString("fullName") == null ? "" : doc.getString("fullName"));
                            row.put("gender", doc.getString("gender") == null ? "" : doc.getString("gender"));
                            row.put("school", doc.getString("school") == null ? "" : doc.getString("school"));
                            row.put("stage", doc.getString("stage") == null ? "" : doc.getString("stage"));
                            row.put("location", doc.getString("location") == null ? "" : doc.getString("location"));
                            Object accountAge = doc.get("age");
                            if (accountAge != null) row.put("age", accountAge);
                            Object createdAt = doc.get("createdAt");
                            if (createdAt instanceof Number) row.put("createdAt", ((Number) createdAt).longValue());
                            else if (createdAt instanceof com.google.firebase.Timestamp) row.put("createdAt", ((com.google.firebase.Timestamp) createdAt).toDate().getTime());
                            row.put("emailVerificationRequired", Boolean.TRUE.equals(doc.getBoolean("emailVerificationRequired")));
                            userRows.add(row);
                        } catch (Exception ignored) { }
                    }
                    finish.run();
                })
                .addOnFailureListener(e -> { failed[0] = true; failureMessage[0] = "Could not read user accounts. Check that the latest Firestore rules are published."; finish.run(); });
            firestore.collection("passwordResetRequests").get()
                .addOnSuccessListener(snapshot -> {
                    for (com.google.firebase.firestore.DocumentSnapshot doc : snapshot.getDocuments()) {
                        JSONObject row = new JSONObject();
                        try {
                            row.put("id", doc.getId());
                            row.put("status", doc.getString("status") == null ? "pending" : doc.getString("status"));
                            row.put("username", doc.getString("username") == null ? "" : doc.getString("username"));
                            row.put("email", doc.getString("email") == null ? "" : doc.getString("email"));
                            row.put("message", doc.getString("message") == null ? "" : doc.getString("message"));
                            row.put("role", doc.getString("role") == null ? "" : doc.getString("role"));
                            row.put("phone", doc.getString("phone") == null ? "" : doc.getString("phone"));
                            row.put("fullName", doc.getString("fullName") == null ? "" : doc.getString("fullName"));
                            row.put("school", doc.getString("school") == null ? "" : doc.getString("school"));
                            row.put("classLevel", doc.getString("classLevel") == null ? "" : doc.getString("classLevel"));
                            requestRows.add(row);
                        } catch (Exception ignored) { }
                    }
                    finish.run();
                })
                .addOnFailureListener(e -> { failed[0] = true; failureMessage[0] = "Could not read password-reset requests. Check that the latest Firestore rules are published."; finish.run(); });
        }

        @JavascriptInterface
        public void handleAdminRecoveryRequest(String requestId, String action, String callback) {
            FirebaseUser current = firebaseAuth.getCurrentUser();
            if (current == null || current.getEmail() == null ||
                    !"charlestoh1@gmail.com".equalsIgnoreCase(current.getEmail()) || !current.isEmailVerified()) {
                send(callback, error("Verified administrator access is required."));
                return;
            }
            if (requestId == null || requestId.trim().isEmpty() ||
                    !("send_reset".equals(action) || "resolve".equals(action))) {
                send(callback, error("Invalid recovery action."));
                return;
            }
            com.google.firebase.firestore.DocumentReference requestRef =
                    firestore.collection("passwordResetRequests").document(requestId.trim());
            if ("resolve".equals(action)) {
                requestRef.update("status", "resolved", "resolvedAt",
                        com.google.firebase.firestore.FieldValue.serverTimestamp())
                    .addOnSuccessListener(unused -> {
                        JSONObject out = new JSONObject();
                        try { out.put("ok", true); out.put("message", "Request marked as resolved."); } catch (Exception ignored) { }
                        send(callback, out);
                    })
                    .addOnFailureListener(e -> send(callback, error("Could not mark this request as resolved: " + (e.getMessage() == null ? "Firestore rejected the update. Please check that the latest firestore.rules are published." : e.getMessage()))));
                return;
            }
            requestRef.get().addOnSuccessListener(request -> {
                if (!request.exists()) {
                    send(callback, error("Password recovery request was not found."));
                    return;
                }
                String requestRole = request.getString("role");
                if ("teacher".equals(requestRole)) {
                    String teacherEmail = request.getString("email");
                    if (teacherEmail == null || !teacherEmail.trim().matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$")) {
                        send(callback, error("The teacher's registered email address is missing or invalid."));
                        return;
                    }
                    firebaseAuth.sendPasswordResetEmail(teacherEmail.trim())
                        .addOnSuccessListener(unused -> requestRef.update("status", "email_sent",
                                "emailSentAt", com.google.firebase.firestore.FieldValue.serverTimestamp())
                            .addOnSuccessListener(done -> {
                                JSONObject out = new JSONObject();
                                try { out.put("ok", true); out.put("message", "Password-reset link sent to the teacher's registered email address."); } catch (Exception ignored) { }
                                send(callback, out);
                            })
                            .addOnFailureListener(e -> send(callback, error("The email was sent, but the request status could not be updated. Refresh the dashboard."))))
                        .addOnFailureListener(e -> send(callback, error(friendlyAuthError(e))));
                    return;
                }
                if (!"student".equals(requestRole)) {
                    send(callback, error("This recovery request has an unsupported account type."));
                    return;
                }
                String username = request.getString("username");
                if (username == null || username.trim().isEmpty()) {
                    send(callback, error("The student's username is missing."));
                    return;
                }
                firestore.collection("users").whereEqualTo("username", username.trim()).limit(1).get()
                    .addOnSuccessListener(matches -> {
                        if (matches.isEmpty()) {
                            send(callback, error("No registered student account matches this username."));
                            return;
                        }
                        com.google.firebase.firestore.DocumentSnapshot studentProfile = matches.getDocuments().get(0);
                        String email = studentProfile.getString("email");
                        // Older student profiles may have the real email stored in the username field.
                        if (email == null || email.trim().isEmpty()) email = studentProfile.getString("username");
                        if (email != null) email = email.trim().toLowerCase(java.util.Locale.ROOT);
                        if (email == null || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") ||
                                email.toLowerCase(java.util.Locale.ROOT).endsWith("@students.snowquiz.app")) {
                            send(callback, error("This student account has no active email address. Ask the parent or guardian to provide one, then update the account email before sending a reset link."));
                            return;
                        }
                        firebaseAuth.sendPasswordResetEmail(email)
                            .addOnSuccessListener(unused -> requestRef.update("status", "email_sent")
                                .addOnSuccessListener(done -> {
                                    JSONObject out = new JSONObject();
                                    try { out.put("ok", true); out.put("message", "Password-reset link sent to the student's registered email address."); } catch (Exception ignored) { }
                                    send(callback, out);
                                })
                                .addOnFailureListener(e -> send(callback, error("The email was sent, but the request status could not be updated. Refresh the dashboard."))))
                            .addOnFailureListener(e -> send(callback, error(friendlyAuthError(e))));
                    })
                    .addOnFailureListener(e -> send(callback, error("Could not find the student's registered email. Check Firestore rules.")));
            }).addOnFailureListener(e -> send(callback, error("Could not read the recovery request.")));
        }

        @JavascriptInterface
        public void signOut(String callback) {
            firebaseAuth.signOut();
            authPrefs.edit().remove("role").remove("loginDisplay").remove("accountUid").apply();
            JSONObject out = new JSONObject();
            try { out.put("ok", true); out.put("message", "Signed out."); } catch (Exception ignored) { }
            send(callback, out);
        }

        private JSONObject error(String message) {
            JSONObject out = new JSONObject();
            try { out.put("ok", false); out.put("message", message); } catch (Exception ignored) { }
            return out;
        }
    }

    private boolean isNetworkAvailable() {
        try {
            android.net.ConnectivityManager cm =
                    (android.net.ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
            android.net.NetworkInfo info = cm == null ? null : cm.getActiveNetworkInfo();
            return info != null && info.isConnected();
        } catch (Exception e) { return false; }
    }

    private String friendlyAuthError(Exception error) {
        String message = error == null ? "" : String.valueOf(error.getMessage());
        String lower = message.toLowerCase(java.util.Locale.ROOT);
        if (lower.contains("invalid_login_credentials") ||
                lower.contains("invalid-credential") ||
                lower.contains("wrong-password") ||
                lower.contains("user-not-found") ||
                lower.contains("invalid password") ||
                lower.contains("password is invalid") ||
                lower.contains("email address is badly formatted")) {
            return "Email or password is incorrect. Please check your details and try again.";
        }
        if (lower.contains("already in use") || lower.contains("email-already-in-use"))
            return "This email already has an account. Please sign in.";
        if (lower.contains("badly formatted") || lower.contains("invalid email"))
            return "Please enter a valid email address.";
        if (lower.contains("network"))
            return "Network unavailable. Connect to the internet and try again.";
        if (lower.contains("password") && lower.contains("credential"))
            return "Email or password is incorrect. Please check your details and try again.";
        return "Unable to sign in. Check your email, password and internet connection.";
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
        if (webView == null) {
            showExitConfirmation();
            return;
        }
        // Navigate within the web app first. Exit is confirmed only on its welcome screen.
        webView.evaluateJavascript(
                "(function(){try{return !!(window.handleAndroidBack && window.handleAndroidBack());}catch(e){return false;}})()",
                value -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (!"true".equals(value)) showExitConfirmation();
                });
    }

    private void showExitConfirmation() {
        new android.app.AlertDialog.Builder(this)
                .setTitle("Exit Snow Quiz App")
                .setMessage("Do you want to exit the app?")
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

// Build trigger: compile with the corrected JavaScript interface annotation.

// Build trigger: rebuild APK with the admin sign-in feedback fix.

// Build trigger: rebuild APK with single-response sign-in handling.
