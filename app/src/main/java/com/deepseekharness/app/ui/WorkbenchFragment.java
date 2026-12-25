package com.deepseekharness.app.ui;

import android.content.Intent;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import com.deepseekharness.app.util.UiText;
import com.deepseekharness.app.workbench.WorkbenchActivity;

/** Native entry point for the project-scoped Agent workspace. */
public final class WorkbenchFragment extends Fragment {

  @Nullable
  @Override
  public View onCreateView(
    @NonNull LayoutInflater inflater,
    @Nullable ViewGroup parent,
    @Nullable Bundle saved
  ) {
    LinearLayout root = new LinearLayout(requireContext());
    root.setOrientation(LinearLayout.VERTICAL);
    int pad = Math.round(20 * getResources().getDisplayMetrics().density);
    root.setPadding(pad, pad, pad, pad);
    TextView title = new TextView(requireContext());
    title.setText(
      UiText.choose("Agent 工作区 · 预览版", "Agent workspace · preview")
    );
    title.setTextSize(23);
    root.addView(title);
    TextView description = new TextView(requireContext());
    description.setText(
      UiText.choose(
        "独立项目对话、目标与任务、系统和用户提示词、多模型子代理、TXT 与 Skills、目录自动存档及图片/视频接口。现有 DSH 对话仍在原 Web 页面中，本工作区使用独立会话存储。",
        "Project conversations, goals, system/user prompts, multi-model agents, TXT/Skills, directory sync and media APIs. Existing DSH conversations remain in the original Web UI; this workspace uses independent session storage."
      )
    );
    description.setPadding(0, pad, 0, pad);
    root.addView(description);
    Button open = new Button(requireContext());
    open.setText(UiText.choose("打开 Agent 工作区", "Open Agent workspace"));
    open.setOnClickListener(v ->
      startActivity(new Intent(requireContext(), WorkbenchActivity.class))
    );
    root.addView(open);
    Button device = new Button(requireContext());
    device.setText(
      UiText.choose("虚拟屏总控与预览", "Virtual screen and preview")
    );
    device.setOnClickListener(v ->
      startActivity(new Intent(requireContext(), WorkbenchDeviceActivity.class))
    );
    root.addView(device);
    return root;
  }
}
