package com.headsup.app;
import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;

public class MainActivity extends Activity {
private static final int FILE_REQ = 51001;
private ValueCallback mFileCallback;
private WebView webView;

@Override
protected void onCreate(Bundle savedInstanceState) {
super.onCreate(savedInstanceState);
requestWindowFeature(Window.FEATURE_NO_TITLE);
getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
WindowManager.LayoutParams.FLAG_FULLSCREEN);
webView = new WebView(this);
WebSettings ws = webView.getSettings();
ws.setJavaScriptEnabled(true);
ws.setDomStorageEnabled(true);   // 词库/牌堆 localStorage 持久化
ws.setCacheMode(WebSettings.LOAD_NO_CACHE);
ws.setAllowFileAccess(true);
ws.setUseWideViewPort(true);
ws.setLoadWithOverviewMode(true);
ws.setTextZoom(100);
// 词库导出桥(WebView 内 <a download> 无效,存文件必须走原生)
webView.addJavascriptInterface(new Bridge(this), "Android");
webView.setWebViewClient(new WebViewClient());
// 词库导入的文件选择器:API 21+ 未重写 onShowFileChooser 时 <input type=file> 无响应。
// static 嵌套类 + raw ValueCallback(d8 8.2.2 限制:无匿名类、无泛型签名)。
webView.setWebChromeClient(new FileChooserClient(this));
webView.loadUrl("file:///android_asset/index.html");
setContentView(webView);
hideSystemBars();
}

/** 沉浸全屏:隐藏状态栏与导航栏(游戏界面)。 */
private void hideSystemBars() {
View d = getWindow().getDecorView();
d.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
| View.SYSTEM_UI_FLAG_FULLSCREEN
| View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
| View.SYSTEM_UI_FLAG_LAYOUT_STABLE
| View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
| View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
}

@Override
public void onWindowFocusChanged(boolean hasFocus) {
super.onWindowFocusChanged(hasFocus);
if (hasFocus) hideSystemBars();
}

@Override
protected void onPause() {
// 后台时页面倒计时暂停;回前台由 __resume() 从暂停处继续
if (webView != null) webView.evaluateJavascript("window.__pause && window.__pause()", null);
super.onPause();
}

@Override
protected void onResume() {
super.onResume();
if (webView != null) webView.evaluateJavascript("window.__resume && window.__resume()", null);
}

@Override
protected void onActivityResult(int requestCode, int resultCode, Intent data) {
if (requestCode == FILE_REQ) {
Uri[] uris = null;
if (resultCode == RESULT_OK && data != null) {
// 多选回传为 ClipData(getData() 为 null 被当"取消");单选走 getData()
java.util.ArrayList<Uri> list = new java.util.ArrayList<Uri>();
if (data.getClipData() != null) {
android.content.ClipData cd = data.getClipData();
for (int i = 0; i < cd.getItemCount(); i++) list.add(cd.getItemAt(i).getUri());
} else if (data.getData() != null) {
list.add(data.getData());
}
if (!list.isEmpty()) uris = (Uri[]) list.toArray(new Uri[list.size()]);
}
if (mFileCallback != null) {
mFileCallback.onReceiveValue(uris);
mFileCallback = null;
}
return;
}
super.onActivityResult(requestCode, resultCode, data);
}

@Override
public void onBackPressed() {
// 页面有弹窗时先收弹窗(返回 true=已处理);无弹窗时退出应用。
// raw ValueCallback(onReceiveValue(Object))避开 d8 8.2.2 泛型 NPE。
webView.evaluateJavascript("(window.__headsUpBack ? window.__headsUpBack() : false)",
new BackHandler(this));
}

/** 返回手势回调:页面未处理(false)时结束 Activity。 */
static class BackHandler implements ValueCallback {
private final Activity activity;
BackHandler(Activity activity) { this.activity = activity; }
@Override
public void onReceiveValue(Object result) {
String r = (result == null) ? null : String.valueOf(result);
if ("true".equals(r)) return;   // 页面已处理(收起弹窗)
activity.finish();
}
}

/** 提供给页面 JS 的原生能力:Toast 与词库 JSON 导出。 */
static class Bridge {
private final MainActivity activity;
Bridge(MainActivity activity) { this.activity = activity; }
@JavascriptInterface
public void toast(final String msg) {
activity.runOnUiThread(new ToastRunner(activity, msg));
}
/** 词库 JSON 导出:非图片 MIME 走 MediaStore Downloads 表(API<29 写公共 Downloads 免权限),
 *  保存目录 Download/HeadsUp,与导入选择器的初始定位一致。 */
@JavascriptInterface
public void saveTextFile(final String filename, final String text) {
try {
final String dirName = "HeadsUp";
final String safe = (filename == null || filename.length() == 0) ? "library.json" : filename;
final byte[] data = (text == null ? "" : text).getBytes("UTF-8");
final android.content.ContentResolver cr = activity.getContentResolver();
if (Build.VERSION.SDK_INT >= 29) {
android.content.ContentValues cv = new android.content.ContentValues();
cv.put(android.provider.MediaStore.Downloads.DISPLAY_NAME, safe);
cv.put(android.provider.MediaStore.Downloads.MIME_TYPE, "application/json");
cv.put(android.provider.MediaStore.Downloads.RELATIVE_PATH, "Download/" + dirName);
final Uri uri = cr.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
if (uri == null) throw new RuntimeException("MediaStore insert null");
OutputStream os = cr.openOutputStream(uri);
os.write(data); os.flush(); os.close();
} else {
File dir = new File(android.os.Environment
.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), dirName);
if (!dir.exists()) dir.mkdirs();
File out = new File(dir, safe);
FileOutputStream fos = new FileOutputStream(out);
fos.write(data); fos.flush(); fos.close();
}
activity.runOnUiThread(new ToastRunner(activity, "已保存 " + safe));
} catch (final Exception e) {
activity.runOnUiThread(new ToastRunner(activity, "保存失败: " + e.getMessage()));
}
}
}

/** Toast 须在 UI 线程显示。 */
static class ToastRunner implements Runnable {
private final Activity activity;
private final String msg;
ToastRunner(Activity activity, String msg) { this.activity = activity; this.msg = msg; }
@Override
public void run() {
Toast.makeText(activity, msg, Toast.LENGTH_SHORT).show();
}
}

/** 文件选择器(词库导入):static 嵌套类,结果经 onActivityResult 回传 WebView。 */
static class FileChooserClient extends WebChromeClient {
private final MainActivity activity;
FileChooserClient(MainActivity activity) { this.activity = activity; }
@Override
public boolean onShowFileChooser(WebView v, ValueCallback cb, FileChooserParams params) {
if (activity.mFileCallback != null) { activity.mFileCallback.onReceiveValue(null); }
activity.mFileCallback = cb;
try {
Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
intent.addCategory(Intent.CATEGORY_OPENABLE);
intent.setType("*/*");
String[] accTypes = params.getAcceptTypes();
java.util.ArrayList<String> mimes = new java.util.ArrayList<String>();
if (accTypes != null) {
for (int i = 0; i < accTypes.length; i++) {
String t = accTypes[i];
// 只收真 MIME(含 "/"),".json" 之类的扩展名条目不进 EXTRA_MIME_TYPES
if (t != null && t.length() > 0 && t.indexOf('/') >= 0 && !t.equals("*/*")) mimes.add(t);
}
}
if (!mimes.isEmpty()) {
intent.putExtra(Intent.EXTRA_MIME_TYPES, mimes.toArray(new String[mimes.size()]));
}
intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
// json 词库选择器初始定位到导出目录 Download/HeadsUp(API 26+;目录不存在时自动回退默认位置,
// 避免 DocumentsUI 记住其他 App 污染过的浏览位置)
StringBuilder accept = new StringBuilder();
if (accTypes != null) { for (String t : accTypes) accept.append(t).append(','); }
if (accept.indexOf("json") >= 0 && Build.VERSION.SDK_INT >= 26) {
try {
android.net.Uri dir = android.provider.DocumentsContract.buildDocumentUri(
"com.android.externalstorage.documents", "primary:Download/HeadsUp");
intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI, dir);
} catch (Exception ignore) { /* 定位失败不影响选择功能 */ }
}
activity.startActivityForResult(intent, FILE_REQ);
return true;
} catch (Exception e) {
activity.mFileCallback = null;
// 勿静默吞异常:显式 toast,按钮无反应时用户可诊断
activity.runOnUiThread(new ToastRunner(activity, "文件选择器打开失败: " + e.getMessage()));
return false;
}
}
}
}
