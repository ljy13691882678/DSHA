# Agent 工作区首个源码测试版

入口：设置 → Agent 工作区 → 打开 Agent 工作区。浅色松绿界面采用四个固定导航入口，其他能力收进更多；消息操作左对齐、小图标和小字。

## 已接入

- 独立规划主体、栏目、对话、目标、手动任务与 AI 规划确认；系统提示词按全局/主体/会话作用，用户提示词按会话独立。
- OpenAI-compatible HTTPS API 配置、请求模型列表、按难度推荐路由及思考参数映射；API Key 复用 KeyVault，经 Keystore 加密，不进入导出文件。
- 最多 10 个分析子代理，最多 3 个并发；状态来自实际请求，未确认的远端结果不自动重试。生成结果需人工验收，不能代替设备工具执行回执。
- TXT 分块与主体内检索、最多两项相关 Skills 按需正文加载、技能导入导出与 AI 总结草稿、可配置上下文预算与压缩阈值。
- AtomicFile 本机保存，SAF 授权目录自动同步；主体/会话的上下文和记忆分层存储，也可单 JSON 文件存放。
- 图片与无音轨视频接口配置、对话融合提示词、AI 优化提示词、请求预览、显式提交及视频状态查询；供应商协议需与配置匹配。
- 原生 Agent 任务页按任务 key 复用卡片，只重建发生变化的卡片，空列表不再每秒重建。

## 边界与未验收项

本工作区使用独立会话存储，并未接入原 DSH Web 的工具执行循环或迁移其历史。子代理当前执行独立的模型分析请求。Root PTY、原 DSH 插件栏动态溢出菜单与原 Web 的 Skills 注入链尚不在此批源码范围；不能把新工作区能力记为原 Web 已修复。

无真实提供方凭据的本地验证使用原生桥替身，仅验证界面到请求的参数与状态流；真实网络、Keystore、SAF 写入、设备旋转、大字体和长时性能仍需 APK 真机验收。媒体协议只覆盖常见 JSON 请求，未支持二进制成品下载、Responses API 或自动工具调用。此测试版界面正文以中文为主，原生入口提供中英文。

## 复用与来源

用的是仓库已有 KeyVault、AndroidX WebViewAssetLoader、Android Activity Result/SAF、AtomicFile 和仓库 test-package.yml。新增的是主体隔离的工作区编排及页面，并未增加 APK 第三方依赖。已检查目标仓库现有实现和 AndroidX/Android 原生 API；未找到可直接完整满足该产品状态与数据隔离要求的现成组件。

来源：GitHub https://github.com/ljy13691882678/DSHA （DSHA，基线 cf2a6a9ca4230ca190afcb439cb2b26e18259c32，2026-12-25）。

## 验证

```sh
node --test tools/tests/workbench.test.mjs
```

核心测试覆盖项目/会话隔离、角色继承、代理上限与并发、未知结果恢复、路由适配、TXT 检索、Skills 按需加载、上下文预算、任务依赖和端点验证。源码契约工作流中固定执行上述测试；APK 使用原有测试构建与测试证书，可和正式包共存，不创建正式 Release。


## 虚拟屏双开关与本版界面

“更多 → 虚拟屏”以及原生工作区入口均可进入虚拟屏面板。总控复用 ScreenMode.request，开启选择 VIRTUAL，关闭选择 OFF 并核对 Core 关闭结果；不自动切回 PHYSICAL。显示开关独立控制页内预览与悬浮预览，隐藏不停止 Core；开启悬浮显示需 Android 显示在其他应用上层权限。已有虚拟屏页仍可选择应用、查看画面与操作。应用是否支持多显示、输入法和单实例迁移行为需真机核对，不能保证所有应用完全不影响主屏。

使用 Modern Web Guidance 1.0.5（Apache-2.0）的响应式、无障碍、表单形态与性能指导，调整固定四栏导航、弹窗尺寸、安全区、小屏网格、焦点、减少动画偏好和消息操作布局。指导工具仅在开发时使用，不增加 APK 依赖，也不把广告中的成功率当作本项目测试结果。

来源：GitHub https://github.com/GoogleChrome/modern-web-guidance-src （GoogleChrome / Modern Web Guidance，1.0.5，2026-12-25）。


Skills 面板增加“添加 Modern Web Guidance”：导入固定 1.0.5 的离线响应式指南技能，按相关请求加载，正文小于 6000 字符；不是一次性注入完整指南库。来源、Apache-2.0 LICENSE 与 THIRD_PARTY_NOTICES 随包保留。
