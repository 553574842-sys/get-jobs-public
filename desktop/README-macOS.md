# GetJobs · macOS Apple Silicon 测试包

适用于苹果 M 系列芯片，macOS 13.5 或更新版本。沿用已确认的极简界面和“机会之门”图标。

已内置 Java 21、Node.js 和匹配的浏览器，无须收件人安装开发环境或另外安装 Chrome。首次使用需登录自己的招聘平台账号，填写自己的岗位、城市、薪资和打招呼文案。AI 功能默认关闭，基础投递不要求 AI API 密钥。

**本文件随测试包分发。测试包未完成 Developer ID 签名和 Apple 公证，不具备“发给别人直接打开”的正式发行条件。** `build-info.json` 记录真实验证状态；`macOSLaunchTested: false` 表示尚未在 Mac 上通过启动测试。请不要将本包作为正式版交付。

数据默认位于 `~/Library/Application Support/GetJobs/data`。首次启动创建空白数据库，不含任何人的登录态、密钥、图片简历或投递记录。日志位于数据目录的 `desktop-backend.log`。关闭软件会停止本窗口启动的后端及任务。

开发者构建、Mac 自动测试和正式签名流程见源码中的 `desktop/MAC-RELEASE.md`。

含领英模块的构建会在 `build-info.json` 标记 `linkedInIncluded: true`。领英支持站内 Easy Apply，需单独上传 PDF、填写条件并登录；默认逐份确认，可选择自动提交。缺失答案或提交结果不明确时暂停。Mac 上的实际平台登录和投递仍需验证。

应用遵循仓库的 PolyForm Noncommercial 1.0.0 授权。Electron、Node、Java 和浏览器的许可证及相关声明随包保留。
