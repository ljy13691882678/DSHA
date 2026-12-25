package com.deepseekharness.app.ui;

import android.app.Activity;
import android.content.Intent;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.appcompat.widget.SwitchCompat;
import com.deepseekharness.app.screen.ScreenMode;
import com.deepseekharness.app.util.ScreenModePolicy.Mode;
import com.deepseekharness.app.util.UiText;
import com.deepseekharness.app.util.VirtualScreenLifecycleState;
import com.deepseekharness.app.vscreen.VirtualScreenActivity;
import com.deepseekharness.app.vscreen.VirtualScreenManager;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** 原生双开关：关闭预览不会关闭显示；关闭总控不会切换到实体屏。 */
public final class WorkbenchScreenControls extends LinearLayout {

  private static final ExecutorService WORK = Executors.newSingleThreadExecutor();
  private final Activity owner;
  private final SwitchCompat master, preview;
  private final TextView status;
  private boolean rendering, busy;

  public WorkbenchScreenControls(Activity activity) {
    super(activity);
    owner = activity;
    setOrientation(VERTICAL);
    int pad = Math.round(20 * getResources().getDisplayMetrics().density);
    setPadding(pad, pad, pad, pad);
    TextView heading = new TextView(activity);
    heading.setText(UiText.choose("虚拟屏 · 独立运行", "Virtual screen · independent display"));
    heading.setTextSize(22);
    addView(heading);
    TextView description = new TextView(activity);
    description.setText(
        UiText.choose(
            "总控开启后，助手的识屏目标设为虚拟屏。显示开关只控制预览显示，隐藏后任务仍可继续。部分应用不支持独立显示，实际行为以设备为准。",
            "The master switch selects the virtual display for assistant screen actions. The preview switch only changes preview visibility; hiding it keeps the session running. Some apps do not support independent displays."));
    description.setPadding(0, pad, 0, pad);
    addView(description);
    master = new SwitchCompat(activity);
    master.setText(UiText.choose("虚拟屏总控", "Enable virtual screen"));
    master.setMinHeight(Math.round(52 * getResources().getDisplayMetrics().density));
    master.setOnCheckedChangeListener(
        (button, enabled) -> {
          if (!rendering) changeMaster(enabled);
        });
    addView(master);
    status = new TextView(activity);
    preview = new SwitchCompat(activity);
    preview.setText(UiText.choose("显示虚拟屏预览", "Show virtual screen preview"));
    preview.setMinHeight(Math.round(52 * getResources().getDisplayMetrics().density));
    preview.setOnCheckedChangeListener(
        (button, shown) -> {
          if (rendering) return;
          try {
            com.deepseekharness.app.vscreen.VirtualScreenPreviewSettings.setMode(
                owner,
                shown
                    ? com.deepseekharness.app.util.VirtualScreenPreviewPolicy.Mode.FULL
                    : com.deepseekharness.app.util.VirtualScreenPreviewPolicy.Mode.OFF);
            setPreviewVisible(shown);
          } catch (RuntimeException error) {
            status.setText(UiText.choose("预览设置未完成", "Preview setting failed"));
          }
          refresh();
        });
    addView(preview);
    status.setPadding(0, pad, 0, pad);
    addView(status);
    Button open = new Button(activity);
    open.setText(UiText.choose("打开虚拟屏与应用面板", "Open virtual display and apps"));
    open.setOnClickListener(
        v -> owner.startActivity(new Intent(owner, VirtualScreenActivity.class)));
    addView(open);
    Button permissions = new Button(activity);
    permissions.setText(UiText.choose("设备通道与识屏授权", "Device channels and screen permissions"));
    permissions.setOnClickListener(
        v ->
            owner.startActivity(
                MainActivity.navigationIntent(owner)
                    .putExtra(MainActivity.EXTRA_OPEN_DEVICE_GRANTS, true)));
    addView(permissions);
    Button back = new Button(activity);
    back.setText(UiText.choose("返回工作区", "Back to workspace"));
    back.setOnClickListener(v -> owner.finish());
    addView(back);
    refresh();
  }

  private void setPreviewVisible(boolean shown) {
    var overlay = VirtualScreenManager.from(owner).overlay();
    if (!shown) {
      owner
          .getSharedPreferences(com.deepseekharness.app.util.Constants.PREFS, 0)
          .edit()
          .putBoolean("vscreen_float_preview", false)
          .apply();
      overlay.hide();
    } else if (!overlay.enabled()) {
      overlay.toggle(owner);
    } else {
      overlay.restore();
    }
  }

  public void refresh() {
    if (owner.isDestroyed() || busy) return;
    VirtualScreenManager manager = VirtualScreenManager.from(owner);
    rendering = true;
    try {
      master.setChecked(ScreenMode.current(owner) == Mode.VIRTUAL);
      master.setEnabled(VirtualScreenManager.supported(owner));
      preview.setChecked(
          manager.overlay().enabled()
              || (!com.deepseekharness.app.vscreen.VirtualScreenPreviewSettings.collapsed(owner)
                  && com.deepseekharness.app.vscreen.VirtualScreenPreviewSettings.mode(owner)
                      != com.deepseekharness.app.util.VirtualScreenPreviewPolicy.Mode.OFF));
      preview.setEnabled(master.isChecked() && !manager.generation().isEmpty());
      status.setText(
          UiText.format(
              UiText.choose("运行状态：%s · 通道：%s", "State: %s · channel: %s"),
              manager.lifecycleState().name(),
              manager.channel()));
    } finally {
      rendering = false;
    }
  }

  private void changeMaster(boolean enabled) {
    if (busy) return;
    busy = true;
    master.setEnabled(false);
    preview.setEnabled(false);
    status.setText(UiText.choose("正在更新虚拟屏状态…", "Updating virtual screen state…"));
    android.content.Context app = owner.getApplicationContext();
    WORK.execute(
        () -> {
          String error = "";
          try {
            var manager = VirtualScreenManager.from(app);
            var result = ScreenMode.request(app, enabled ? Mode.VIRTUAL : Mode.OFF, "portrait");
            if (!result.ok() || !result.code.isEmpty())
              error = result.code.isEmpty() ? result.outcome.name() : result.code;
            // 即使原来已为 off，操作者单独创建的显示仍需按现有身份回收。
            if (!enabled && manager.lifecycleState() != VirtualScreenLifecycleState.STOPPED) {
              var closed = manager.close();
              if (!closed.optBoolean("ok")) {
                error = closed.optString("error", "VSCREEN_CLEANUP_PENDING");
              } else {
                var off = ScreenMode.request(app, Mode.OFF, "portrait");
                error =
                    off.ok() && off.code.isEmpty()
                        ? ""
                        : off.code.isEmpty() ? off.outcome.name() : off.code;
              }
            }
          } catch (RuntimeException failure) {
            error = failure.getClass().getSimpleName();
          }
          String problem = error;
          owner.runOnUiThread(
              () -> {
                busy = false;
                if (owner.isDestroyed()) return;
                if (!enabled) {
                  com.deepseekharness.app.vscreen.VirtualScreenPreviewSettings.setMode(
                      owner, com.deepseekharness.app.util.VirtualScreenPreviewPolicy.Mode.OFF);
                  setPreviewVisible(false);
                }
                refresh();
                if (!problem.isEmpty())
                  status.setText(
                      UiText.format(
                          UiText.choose("虚拟屏状态需检查：%s", "Check virtual screen state: %s"), problem));
              });
        });
  }
}
