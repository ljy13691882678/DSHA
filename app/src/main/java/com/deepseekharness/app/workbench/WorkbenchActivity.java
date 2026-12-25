package com.deepseekharness.app.workbench;

import android.annotation.SuppressLint;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.util.AtomicFile;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.widget.Toast;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.webkit.WebViewAssetLoader;
import androidx.webkit.WebViewClientCompat;
import com.deepseekharness.app.data.KeyVault;
import com.deepseekharness.app.util.UiText;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/** Private, asset-only Agent workspace. No bridge is attached to arbitrary web content. */
public final class WorkbenchActivity extends AppCompatActivity {

  private static final String ORIGIN = "https://appassets.androidplatform.net";
  private static final int STATE_LIMIT = 24 * 1024 * 1024;
  private static final int RESPONSE_LIMIT = 32 * 1024 * 1024;
  private final ExecutorService storage = Executors.newSingleThreadExecutor();
  private final ExecutorService requests = Executors.newFixedThreadPool(3);
  private final Map<String, HttpURLConnection> active =
    new ConcurrentHashMap<>();
  private WebView web;
  private volatile boolean closed;
  private String pickingId;
  private String pendingExport;
  private final ActivityResultLauncher<Uri> directory =
    registerForActivityResult(
      new ActivityResultContracts.OpenDocumentTree(),
      this::selectedDirectory
    );
  private final ActivityResultLauncher<String[]> importer =
    registerForActivityResult(
      new ActivityResultContracts.OpenDocument(),
      this::selectedFile
    );
  private final ActivityResultLauncher<String> exporter =
    registerForActivityResult(
      new ActivityResultContracts.CreateDocument("application/octet-stream"),
      this::exportFile
    );

  @SuppressLint("SetJavaScriptEnabled")
  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    web = new WebView(this);
    web.setBackgroundColor(0xfffafbf7);
    web.getSettings().setJavaScriptEnabled(true);
    web.getSettings().setDomStorageEnabled(false);
    web.getSettings().setAllowFileAccess(false);
    web.getSettings().setAllowContentAccess(false);
    web
      .getSettings()
      .setMixedContentMode(
        android.webkit.WebSettings.MIXED_CONTENT_NEVER_ALLOW
      );
    WebViewAssetLoader assets = new WebViewAssetLoader.Builder()
      .addPathHandler(
        "/assets/",
        new WebViewAssetLoader.AssetsPathHandler(this)
      )
      .build();
    web.setWebViewClient(
      new WebViewClientCompat() {
        @Override
        public WebResourceResponse shouldInterceptRequest(
          WebView view,
          WebResourceRequest request
        ) {
          Uri uri = request.getUrl();
          if (
            "appassets.androidplatform.net".equals(uri.getHost()) &&
            "https".equals(uri.getScheme())
          ) {
            if (
              uri.getPath() != null &&
              uri.getPath().startsWith("/assets/workbench/") &&
              uri.getPath().endsWith(".mjs")
            ) {
              try {
                return new WebResourceResponse(
                  "application/javascript",
                  "UTF-8",
                  getAssets().open(uri.getPath().substring(8))
                );
              } catch (IOException missing) {
                return new WebResourceResponse(
                  "text/plain",
                  "UTF-8",
                  new java.io.ByteArrayInputStream(new byte[0])
                );
              }
            }
            return assets.shouldInterceptRequest(uri);
          }
          // Media URLs are rendered as images/video only. They never receive the native interface.
          if (
            !"https".equals(uri.getScheme()) &&
            !"data".equals(uri.getScheme()) &&
            !"blob".equals(uri.getScheme())
          ) {
            return new WebResourceResponse(
              "text/plain",
              "UTF-8",
              new java.io.ByteArrayInputStream(new byte[0])
            );
          }
          return null;
        }

        @Override
        public boolean shouldOverrideUrlLoading(
          WebView view,
          WebResourceRequest request
        ) {
          return !request
            .getUrl()
            .toString()
            .startsWith(ORIGIN + "/assets/workbench/");
        }
      }
    );
    web.addJavascriptInterface(new Bridge(), "DshaNative");
    setContentView(web);
    web.loadUrl(ORIGIN + "/assets/workbench/index.html");
  }

  private final class Bridge {

    @JavascriptInterface
    public void postMessage(String raw) {
      if (closed || raw == null || raw.length() > STATE_LIMIT) return;
      try {
        JSONObject request = new JSONObject(raw);
        String id = request.getString("id");
        String op = request.getString("op");
        JSONObject args = request.optJSONObject("args");
        if (args == null) args = new JSONObject();
        final JSONObject input = args;
        if ("api".equals(op)) {
          requests.execute(() -> execute(id, op, input));
        } else if ("cancel".equals(op)) {
          HttpURLConnection connection = active.remove(
            args.optString("requestId")
          );
          if (connection != null) connection.disconnect();
          reply(id, true, new JSONObject());
        } else {
          storage.execute(() -> execute(id, op, input));
        }
      } catch (Exception failure) {
        // An invalid envelope has no trusted request id to reply to.
      }
    }
  }

  private void execute(String id, String op, JSONObject args) {
    try {
      JSONObject value;
      switch (op) {
        case "api":
          reply(id, true, api(id, args));
          return;
        case "load":
          value = new JSONObject()
            .put("state", readState())
            .put("directory", prefs().getString("tree", ""))
            .put("syncStatus", prefs().getString("syncStatus", ""));
          break;
        case "save":
          String state = args.getString("state");
          if (
            state.getBytes(StandardCharsets.UTF_8).length > STATE_LIMIT
          ) throw new IOException("STATE_TOO_LARGE");
          new JSONObject(state);
          AtomicFile file = new AtomicFile(
            new File(getFilesDir(), "agent-workspace.json")
          );
          java.io.FileOutputStream output = file.startWrite();
          try {
            output.write(state.getBytes(StandardCharsets.UTF_8));
            file.finishWrite(output);
          } catch (Exception error) {
            file.failWrite(output);
            throw error;
          }
          String sync = syncState(new JSONObject(state));
          value = new JSONObject().put("saved", true).put("sync", sync);
          break;
        case "key.set":
          String profile = checkedId(args.getString("profile"));
          String key = args.getString("key");
          if (key.length() > 8192) throw new IOException("KEY_TOO_LONG");
          String encrypted = new KeyVault(this, "dsha_workbench_keys").encrypt(
            key
          );
          if (!key.isEmpty() && encrypted.isEmpty()) throw new IOException(
            "KEYSTORE_WRITE_FAILED"
          );
          if (
            !prefs()
              .edit()
              .putString("key_" + profile, encrypted)
              .commit()
          ) throw new IOException("KEY_WRITE_FAILED");
          value = new JSONObject().put("configured", !encrypted.isEmpty());
          break;
        case "directory.pick":
          pick(id, () -> directory.launch(null));
          return;
        case "file.import":
          pick(id, () ->
            importer.launch(new String[] {
              "text/*",
              "application/json",
              "application/octet-stream",
            })
          );
          return;
        case "file.export":
          String content = args.getString("content");
          if (
            content.getBytes(StandardCharsets.UTF_8).length > STATE_LIMIT
          ) throw new IOException("EXPORT_TOO_LARGE");
          pendingExport = content;
          pick(id, () ->
            exporter.launch(
              args.optString("name", "DSHA-workspace.json").replace('/', '_')
            )
          );
          return;
        case "clipboard":
          String clip = args.getString("text");
          runOnUiThread(() -> {
            android.content.ClipboardManager manager = getSystemService(
              android.content.ClipboardManager.class
            );
            manager.setPrimaryClip(
              android.content.ClipData.newPlainText("DSHA", clip)
            );
          });
          value = new JSONObject();
          break;
        case "skill.builtin":
          try (
            InputStream guide = getAssets().open(
              "workbench/guidance/modern-web-guidance.json"
            )
          ) {
            value = new JSONObject()
              .put("name", "modern-web-guidance.json")
              .put(
                "content",
                new String(
                  readBounded(guide, 1024 * 1024),
                  StandardCharsets.UTF_8
                )
              );
          }
          break;
        case "screen.controls":
          runOnUiThread(() ->
            startActivity(
              new Intent(
                this,
                com.deepseekharness.app.ui.WorkbenchDeviceActivity.class
              )
            )
          );
          value = new JSONObject();
          break;
        case "screen.status":
          var manager =
            com.deepseekharness.app.vscreen.VirtualScreenManager.from(this);
          value = new JSONObject()
            .put(
              "enabled",
              com.deepseekharness.app.screen.ScreenMode.current(this) ==
                com.deepseekharness.app.util.ScreenModePolicy.Mode.VIRTUAL
            )
            .put("running", !manager.generation().isEmpty())
            .put("preview", manager.overlay().enabled())
            .put("state", manager.lifecycleState().name());
          break;
        case "open.dsh":
          var identity = com.deepseekharness.app.core.HarnessController.get(
            this
          ).getReadyWebPageIdentity();
          if (identity == null) throw new IOException("DSH_WEB_NOT_READY");
          runOnUiThread(() ->
            startActivity(
              com.deepseekharness.app.ui.BrowserConversationRoute.conversation(
                this,
                identity.authUrl(),
                null
              )
            )
          );
          value = new JSONObject();
          break;
        default:
          throw new IOException("UNKNOWN_OPERATION");
      }
      reply(id, true, value);
    } catch (Exception error) {
      reply(
        id,
        false,
        new JSONObject(),
        error.getMessage() == null ? "OPERATION_FAILED" : error.getMessage()
      );
    }
  }

  private android.content.SharedPreferences prefs() {
    return getSharedPreferences("dsha_agent_workspace", MODE_PRIVATE);
  }

  private String checkedId(String id) throws IOException {
    if (!id.matches("[A-Za-z0-9_-]{1,100}")) throw new IOException(
      "INVALID_IDENTIFIER"
    );
    return id;
  }

  private String readState() throws IOException {
    AtomicFile file = new AtomicFile(
      new File(getFilesDir(), "agent-workspace.json")
    );
    try (InputStream input = file.openRead()) {
      return new String(
        readBounded(input, STATE_LIMIT),
        StandardCharsets.UTF_8
      );
    } catch (java.io.FileNotFoundException missing) {
      return "";
    }
  }

  private JSONObject api(String id, JSONObject args) throws Exception {
    URI uri = URI.create(args.getString("url"));
    if (
      !"https".equals(uri.getScheme()) ||
      uri.getHost() == null ||
      uri.getUserInfo() != null ||
      uri.getFragment() != null
    ) {
      throw new IOException("HTTPS_ENDPOINT_REQUIRED");
    }
    String method = args.optString("method", "POST");
    if (!method.equals("POST") && !method.equals("GET")) throw new IOException(
      "METHOD_NOT_SUPPORTED"
    );
    HttpURLConnection connection = (HttpURLConnection) uri
      .toURL()
      .openConnection();
    active.put(id, connection);
    try {
      connection.setInstanceFollowRedirects(false);
      connection.setConnectTimeout(20000);
      connection.setReadTimeout(180000);
      connection.setRequestMethod(method);
      String profile = checkedId(args.getString("profile"));
      String encrypted = prefs().getString("key_" + profile, "");
      String key = new KeyVault(this, "dsha_workbench_keys").decryptChecked(
        encrypted
      );
      if (key == null || key.isBlank()) throw new IOException(
        "API_KEY_NOT_CONFIGURED"
      );
      connection.setRequestProperty("Authorization", "Bearer " + key);
      connection.setRequestProperty("Accept", "application/json");
      if (method.equals("POST")) {
        byte[] body = args
          .getJSONObject("body")
          .toString()
          .getBytes(StandardCharsets.UTF_8);
        if (body.length > 4 * 1024 * 1024) throw new IOException(
          "REQUEST_TOO_LARGE"
        );
        connection.setDoOutput(true);
        connection.setRequestProperty(
          "Content-Type",
          "application/json; charset=utf-8"
        );
        connection.setFixedLengthStreamingMode(body.length);
        try (OutputStream output = connection.getOutputStream()) {
          output.write(body);
        }
      }
      int status = connection.getResponseCode();
      // Do not leak credentials to a provider's redirect target or retry POSTs after unknown outcomes.
      try (
        InputStream input = status >= 200 && status < 300
          ? connection.getInputStream()
          : connection.getErrorStream()
      ) {
        String text =
          input == null
            ? ""
            : new String(
                readBounded(input, RESPONSE_LIMIT),
                StandardCharsets.UTF_8
              );
        if (status < 200 || status >= 300) {
          throw new IOException(
            "PROVIDER_HTTP_" + status + " (request not retried)"
          );
        }
        return new JSONObject()
          .put("status", status)
          .put("data", new JSONObject(text));
      }
    } finally {
      active.remove(id);
      connection.disconnect();
    }
  }

  private byte[] readBounded(InputStream input, int limit) throws IOException {
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    byte[] block = new byte[16384];
    int count;
    while ((count = input.read(block)) != -1) {
      if (bytes.size() + count > limit) throw new IOException(
        "CONTENT_TOO_LARGE"
      );
      bytes.write(block, 0, count);
    }
    return bytes.toByteArray();
  }

  private void pick(String id, Runnable launch) {
    runOnUiThread(() -> {
      if (pickingId != null) {
        reply(id, false, new JSONObject(), "FILE_PICKER_BUSY");
        return;
      }
      pickingId = id;
      launch.run();
    });
  }

  private void selectedDirectory(Uri uri) {
    String id = pickingId;
    pickingId = null;
    if (id == null) return;
    if (uri == null) {
      reply(id, false, new JSONObject(), "CANCELLED");
      return;
    }
    storage.execute(() -> {
      try {
        getContentResolver().takePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION |
            Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        );
        if (
          !prefs().edit().putString("tree", uri.toString()).commit()
        ) throw new IOException("DIRECTORY_SAVE_FAILED");
        reply(id, true, new JSONObject().put("directory", uri.toString()));
      } catch (Exception error) {
        reply(id, false, new JSONObject(), "DIRECTORY_PERMISSION_FAILED");
      }
    });
  }

  private void selectedFile(Uri uri) {
    String id = pickingId;
    pickingId = null;
    if (id == null) return;
    if (uri == null) {
      reply(id, false, new JSONObject(), "CANCELLED");
      return;
    }
    storage.execute(() -> {
      try (InputStream input = getContentResolver().openInputStream(uri)) {
        if (input == null) throw new IOException("FILE_NOT_READABLE");
        String name = "import.txt";
        try (
          Cursor cursor = getContentResolver().query(
            uri,
            new String[] { OpenableColumns.DISPLAY_NAME },
            null,
            null,
            null
          )
        ) {
          if (cursor != null && cursor.moveToFirst()) name = cursor.getString(
            0
          );
        }
        byte[] bytes = readBounded(input, 20 * 1024 * 1024);
        String content = new String(bytes, StandardCharsets.UTF_8);
        if (content.indexOf('\0') >= 0) throw new IOException(
          "TEXT_FILE_REQUIRED"
        );
        reply(
          id,
          true,
          new JSONObject()
            .put("name", name)
            .put("content", content)
            .put("bytes", bytes.length)
        );
      } catch (Exception error) {
        reply(id, false, new JSONObject(), "FILE_IMPORT_FAILED_OR_TOO_LARGE");
      }
    });
  }

  private void exportFile(Uri uri) {
    String id = pickingId;
    String content = pendingExport;
    pickingId = null;
    pendingExport = null;
    if (id == null) return;
    if (uri == null) {
      reply(id, false, new JSONObject(), "CANCELLED");
      return;
    }
    storage.execute(() -> {
      try (
        OutputStream output = getContentResolver().openOutputStream(uri, "wt")
      ) {
        if (output == null) throw new IOException("EXPORT_FAILED");
        output.write(content.getBytes(StandardCharsets.UTF_8));
        reply(id, true, new JSONObject().put("exported", true));
      } catch (Exception error) {
        reply(id, false, new JSONObject(), "EXPORT_FAILED");
      }
    });
  }

  private Uri child(
    Uri parent,
    String name,
    boolean directory
  ) throws Exception {
    String id = DocumentsContract.getDocumentId(parent);
    Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(
      parent,
      id
    );
    try (
      Cursor cursor = getContentResolver().query(
        children,
        new String[] {
          DocumentsContract.Document.COLUMN_DOCUMENT_ID,
          DocumentsContract.Document.COLUMN_DISPLAY_NAME,
          DocumentsContract.Document.COLUMN_MIME_TYPE,
        },
        null,
        null,
        null
      )
    ) {
      while (cursor != null && cursor.moveToNext()) {
        if (name.equals(cursor.getString(1))) {
          boolean isDirectory = DocumentsContract.Document.MIME_TYPE_DIR.equals(
            cursor.getString(2)
          );
          if (isDirectory != directory) throw new IOException(
            "SYNC_NAME_CONFLICT"
          );
          return DocumentsContract.buildDocumentUriUsingTree(
            parent,
            cursor.getString(0)
          );
        }
      }
    }
    Uri created = DocumentsContract.createDocument(
      getContentResolver(),
      parent,
      directory ? DocumentsContract.Document.MIME_TYPE_DIR : "application/json",
      name
    );
    if (created == null) throw new IOException("SYNC_CREATE_FAILED");
    return created;
  }

  private void jsonFile(
    Uri parent,
    String name,
    JSONObject json
  ) throws Exception {
    Uri uri = child(parent, name, false);
    try (
      OutputStream output = getContentResolver().openOutputStream(uri, "wt")
    ) {
      if (output == null) throw new IOException("SYNC_WRITE_FAILED");
      output.write(json.toString(2).getBytes(StandardCharsets.UTF_8));
    }
  }

  private String syncState(JSONObject state) {
    String tree = prefs().getString("tree", "");
    JSONObject config = state.optJSONObject("sync");
    if (
      tree.isEmpty() || config == null || !config.optBoolean("enabled", true)
    ) return "local-only";
    try {
      Uri selected = Uri.parse(tree);
      Uri parent = DocumentsContract.buildDocumentUriUsingTree(
        selected,
        DocumentsContract.getTreeDocumentId(selected)
      );
      Uri root = child(parent, "DSHA-workspace", true);
      if ("single".equals(config.optString("mode"))) {
        jsonFile(root, "workspace.json", state);
      } else {
        JSONArray projects = state.getJSONArray("projects");
        JSONArray sessions = state.getJSONArray("sessions");
        for (int i = 0; i < projects.length(); i++) {
          JSONObject project = projects.getJSONObject(i);
          Uri folder = child(root, checkedId(project.getString("id")), true);
          jsonFile(folder, "plan.json", project);
          jsonFile(
            folder,
            "memory.json",
            new JSONObject().put("memory", project.optString("memory"))
          );
          Uri conversations = child(folder, "conversations", true);
          for (int j = 0; j < sessions.length(); j++) {
            JSONObject session = sessions.getJSONObject(j);
            if (
              !project.getString("id").equals(session.getString("project"))
            ) continue;
            Uri conversation = child(
              conversations,
              checkedId(session.getString("id")),
              true
            );
            jsonFile(conversation, "context.json", session);
            jsonFile(
              conversation,
              "memory.json",
              new JSONObject().put("memory", session.optString("memory"))
            );
          }
        }
        jsonFile(root, "workspace.json", state);
        jsonFile(
          root,
          "settings.json",
          new JSONObject()
            .put("settings", state.optJSONObject("settings"))
            .put("profiles", state.optJSONArray("profiles"))
            .put("skills", state.optJSONArray("skills"))
        );
      }
      prefs().edit().putString("syncStatus", "synced").apply();
      return "synced";
    } catch (Exception error) {
      prefs().edit().putString("syncStatus", "directory-write-failed").apply();
      return "directory-write-failed";
    }
  }

  private void reply(String id, boolean ok, JSONObject value) {
    reply(id, ok, value, "");
  }

  private void reply(String id, boolean ok, JSONObject value, String error) {
    try {
      String payload = new JSONObject()
        .put("id", id)
        .put("ok", ok)
        .put("value", value)
        .put("error", error)
        .toString();
      runOnUiThread(() -> {
        if (!closed && web != null) web.evaluateJavascript(
          "window.__nativeReply(" + payload + ")",
          null
        );
      });
    } catch (Exception ignored) {}
  }

  @Override
  protected void onDestroy() {
    closed = true;
    for (HttpURLConnection connection : active.values())
      connection.disconnect();
    active.clear();
    requests.shutdownNow();
    storage.shutdown();
    if (web != null) {
      web.removeJavascriptInterface("DshaNative");
      web.stopLoading();
      web.destroy();
      web = null;
    }
    super.onDestroy();
  }
}
