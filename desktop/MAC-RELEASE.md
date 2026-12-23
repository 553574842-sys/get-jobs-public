# Mac ARM64 发布流程

目标收件人体验：解压 → 拖入应用程序 → 双击 → 登录自己的账号并填写投递条件。保留现有 UI、图标和 Windows 发行目录。

## 当前可验证范围

Windows 可以编译公共代码、组装 ARM64 包，并检查架构、权限、符号链接、干净数据库及压缩包完整性。只有 Apple Silicon macOS 才能执行原生启动、签名和公证检查。未经这些检查的包一律标为测试版，不得宣称可直接对外分发。

## Windows 生成自带环境的候选包

构建机安装 Python 3.11+、Node.js 24、JDK 21，并安装 `front`、`desktop` 依赖后，在项目根目录运行：

```powershell
python desktop/build-mac.py
```

输出 `desktop/release/mac-arm64-candidate/GetJobs-macOS-arm64-unsigned.zip`。已完成前端、JAR 和驱动构建后可用 `--skip-build` 重新打包。软件使用内置运行时，数据库来自已清理的 `desktop/getjobs.db.template`，不会读取构建机的账号配置。基础投递默认关闭 AI。

也可使用 `--skip-build --payload <目录>` 复用已验证的 `getjobs.jar` 和 `ui/`；构建前会核对前端与 JAR 内资源一致。`build-info.json` 中的 `backendSha256` 标识实际打入的后端，`linkedInIncluded` 标识领英模块是否已包含。

浏览器版本由 `desktop/mac-browser.json` 固定，必须与 Patchright driver 的 revision/version 一致。下载走官方 HTTPS 地址并校验固定 SHA-256；浏览器哈希为首次下载后记录的构建锁值，未宣称由供应商另行发布。

## 只有 Windows 时使用托管 Mac

已准备 `.github/workflows/mac-desktop.yml`，需要把源码放到你控制的 GitHub 仓库后，从 Actions 手动运行 **Build Mac Desktop**。本任务没有替你推送代码、运行远程任务或发布软件。

默认不勾选 `distribution`：在 `macos-15` ARM64 托管机上构建，添加仅供测试的本地签名，验证新数据初始化、实际 Electron 界面、Java/SQLite、Node 驱动、内置浏览器和退出清理。测试全程不访问招聘网站、不登录、不投递。成功后提供 `mac-arm64-tested` 测试包，仍不具备正式公证。

勾选 `distribution` 前，在仓库 Secrets 配置以下值：

| Secret | 含义 |
| --- | --- |
| `MAC_SIGN_IDENTITY` | 完整的 `Developer ID Application: 名称 (TEAMID)` 证书名称 |
| `MAC_CERTIFICATE_BASE64` | 含私钥的 Developer ID Application `.p12` 文件的 Base64 |
| `MAC_CERTIFICATE_PASSWORD` | `.p12` 的导出密码 |
| `APPLE_API_KEY_BASE64` | Apple 公证 API `.p8` 私钥的 Base64 |
| `APPLE_API_KEY_ID` | API Key ID |
| `APPLE_API_ISSUER` | API Issuer ID |

证书及公证凭据须从自己的 Apple Developer 账户取得；不要把凭据发到聊天或提交到仓库。脚本使用临时钥匙串，结束后移除，不将凭据打入包中。

## 在已有 Mac 上运行

有 Node.js 24 的 Apple Silicon Mac 可以测试已经生成的候选包：

```sh
python3 desktop/release-mac.py --test
```

正式发布需安装自己的 Developer ID Application 证书，并通过环境变量提供 `MAC_SIGN_IDENTITY` 和已有 `notarytool` 钥匙串配置名 `MAC_NOTARY_PROFILE`，再运行：

```sh
python3 desktop/release-mac.py
```

也支持与上表相同的 `APPLE_API_*` 环境变量。正式流程依次执行嵌套代码签名、严格签名验证、Mac 离线启动测试、Apple 公证、票据装订和 Gatekeeper 检查。任一步失败都不会生成新的正式包。成功输出 `desktop/release/mac-arm64-distribution/GetJobs-macOS-arm64.zip`、SHA-256 和真实发布状态。测试签名不能进入正式输出目录。

原生烟雾测试覆盖启动及内置浏览器链路，平台登录和实际岗位投递仍需用 Mac 上的本人账号验证。未取得 Apple Developer 发布条件和 Mac 验证结果之前，不将候选包当作正式发行版。

参考：[Electron 签名要求](https://www.electronjs.org/docs/latest/tutorial/code-signing)、[Apple 公证流程](https://developer.apple.com/documentation/security/notarizing-macos-software-before-distribution)、[GitHub 托管 Mac 机器](https://docs.github.com/en/actions/reference/runners/github-hosted-runners)。
