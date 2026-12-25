package com.deepseekharness.app.ui;

import android.os.Bundle;
import android.widget.ScrollView;
import androidx.appcompat.app.AppCompatActivity;
import com.deepseekharness.app.util.UiText;

/** 工作区设备面板：显示开关与执行模式分离，复用已有虚拟屏通道。 */
public final class WorkbenchDeviceActivity extends AppCompatActivity {

  private WorkbenchScreenControls controls;

  @Override
  protected void onCreate(Bundle saved) {
    super.onCreate(saved);
    setTitle(UiText.choose("虚拟屏控制", "Virtual screen controls"));
    ScrollView scroll = new ScrollView(this);
    controls = new WorkbenchScreenControls(this);
    scroll.addView(controls);
    setContentView(scroll);
  }

  @Override
  protected void onResume() {
    super.onResume();
    if (controls != null) controls.refresh();
  }
}
