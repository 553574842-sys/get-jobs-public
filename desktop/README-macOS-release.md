# GetJobs · Mac 版

支持苹果 M 系列芯片，系统要求 macOS 13.5 或更新版本。

1. 解压压缩包，将 `GetJobs.app` 拖入“应用程序”。
2. 双击打开。首次打开时，若系统询问是否打开从互联网下载的应用，选择“打开”。
3. 登录你自己的招聘平台账号，填写岗位、城市、薪资和打招呼文案，保存后开始投递。

Java、Node.js 和浏览器已内置，无须安装开发环境、另外安装 Chrome 或执行终端命令。基础投递无须 AI API 密钥；如需启用 AI 功能，请填写你自己的服务配置。

软件需要联网。登录、扫码或平台验证码需由你本人完成。数据保存在本机 `~/Library/Application Support/GetJobs/data`。关闭软件会停止本窗口启动的投递任务。

本包不含其他人的账号或投递记录。`build-info.json` 记录版本和发布检查结果；正式包应显示 `signed`、`notarized`、`macOSLaunchTested`、`distributionReady` 均为 `true`。

应用遵循随包的 PolyForm Noncommercial 1.0.0 授权及各内置组件的相关许可。
