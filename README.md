# Get Jobs

本地运行的求职工作台，支持简历制作、岗位搜索、在线经历填写和投递记录核验。

## 本次更新

- BOSS 直聘识别登录弹窗和页面中的账号状态，避免仅凭残留 Cookie 判断已登录。需要认证时暂停，并保留任务进度。
- 区分岗位列表未加载、登录失效、沟通输入框未出现和发送结果待核验。通过聊天记录确认新消息，避免把旧消息算作新发送。
- 51job 按岗位编号核对详情、附件和申请结果。未取得回执时保留待核验状态。
- 支持岗位筛选、断点恢复和筛选原因统计。可运行 `python tools/delivery_filter_summary.py` 查看当前服务日志的跳过原因。

## 本地启动

准备 JDK 21、Node.js 22 或更高版本、pnpm、Python 3 和 Chrome。首次构建需要联网下载依赖。Windows PowerShell 下在仓库根目录执行以下命令。

```powershell
Set-Location front
pnpm install --frozen-lockfile
pnpm run build:desktop
Set-Location ..
.\gradlew.bat bootJar installPatchrightDriver -x buildFrontend
node desktop/web.cjs --source
```

打开终端提示的本地地址，默认端口为 8787。首次使用请在专用浏览器登录，配置岗位、城市、薪资和投递材料。投递会向招聘方发送信息，请核对后启动。遇到网站验证或回执不明确时，请先检查平台记录。

## 数据与验证

公开源码仅含初始化表结构、平台选项、通用模板和测试样例。简历、账号凭据、浏览器配置、投递历史和本机偏好由使用者在本地生成。不要上传本机数据目录或环境文件。可选的外部企业数据集需另行准备。

服务端测试可使用 Gradle Wrapper 运行。实站验证依赖账号、页面和平台状态，测试通过不代表每个站点都能自动完成投递。

## 许可

本项目基于 [Get Jobs](https://github.com/loks666/get_jobs) 开发，保留上游版权声明。使用与分发须遵守 [PolyForm Noncommercial 1.0.0](LICENSE) 和各第三方组件的许可。公开源码不代表允许商业使用。

