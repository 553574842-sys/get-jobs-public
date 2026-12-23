# Get Jobs 服务端启动

服务端使用 Node.js、Java 21 或以上版本和带 SQLite 3.35 或以上版本的 Python 3。建议使用 Node.js 22 及 Python 3.11 或更新版本。启动入口聚合 Web 静态页面、Java API 和 Python 岗位研究到同一个回环端口。简历、设置和参考资料保存在数据目录中。

## 安装与启动

以运行 Get Jobs 的系统账户解开应用包。应用目录、持久数据目录与企业索引分开放置。把企业索引解压到该账户可读取的目录。

```sh
mkdir -p "$HOME/getjobs/app" "$HOME/getjobs/state" "$HOME/getjobs/index"
tar -xzf getjobs-web.tar.gz -C "$HOME/getjobs/app"
gzip -dc company_index.sqlite3.gz > "$HOME/getjobs/index/company_index.sqlite3"
export GETJOBS_DATA_DIRECTORY="$HOME/getjobs/state"
export GETJOBS_COMPANY_INDEX="$HOME/getjobs/index/company_index.sqlite3"
export GETJOBS_COMPANY_INDEX_READ_ONLY=1
node "$HOME/getjobs/app/desktop/web.cjs" --server
```

默认监听 `127.0.0.1:8787`。可用 `GETJOBS_UI_PORT` 修改端口，用 `GETJOBS_JAVA` 和 `GETJOBS_PYTHON` 选定可执行文件。持久目录初次启动时使用空数据库模板。使用服务管理器时让它以同一系统账户运行，并写入同一组环境配置。

服务器上的基础验证命令。

```sh
curl -fsS http://127.0.0.1:8787/api/health
curl -fsS http://127.0.0.1:8787/research/industries
```

个人使用可以通过 SSH 转发。下面的 `SERVER` 替换为服务器地址，浏览器打开 `http://localhost:8787`。

```sh
ssh -N -L 8787:127.0.0.1:8787 SERVER
```

如果使用域名，先在已有的 HTTPS 反向代理层为整个应用启用访问认证，再将请求转发到 `127.0.0.1:8787`。使用 `GETJOBS_PUBLIC_ORIGIN=https://实际域名` 使研究提交与 PDF 暂存通过同源检查。当前工作台共享一份个人数据和配置，按单用户服务部署。

## 数据和模型

- 预建索引模式可直接读取 SQLite。名录不随应用一同上传。若需要在服务器按 CSV 重建，可设置 `GETJOBS_COMPANY_DIRECTORY` 指向名录目录，并关闭只读模式。索引会读取原三份 CSV 和同目录下的 `uk_no_accounts_filed.csv`。
- 初创和世界 500 强仍用已有核验标记，未报账企业的规模默认为待核实。
- 基础页面、企业筛选和简历编辑可先验收。服务端模型配置在工作台设置里填写。调用 Codex 的研究／生成流程需要该系统账户安装并登录 Codex CLI，可用设置项 `researchCodexExecutable` 指定路径。
- 服务端可将 `GETJOBS_REFERENCE_GROK` 设为 Grok Build CLI 的绝对路径，启用「实习经历参考」的 Grok 文本生成。成员账户用服务运行账户和对应的 `GROK_HOME` 完成 `grok login --device-auth`。如需 HTTPS 代理，`GETJOBS_GROK_PROXY` 仅传给 Grok 生成子进程。JD 截图转录仍使用 Codex。
- 邀请测试站可设置 `GETJOBS_REFERENCE_DEEPSEEK=1`，由 systemd `LoadCredential` 提供名为 `getjobs-reference-deepseek` 的 API 密钥。参考文本和 JD 截图均使用 `deepseek-flash`，站点每日调用上限由 `GETJOBS_REFERENCE_DAILY_LIMIT` 配置（默认 60，按 UTC+8 日期计数）。
- 服务端 PDF 预览和导出需要 Chromium 和中文字体。部署时可按实际路径设置 `JAVA_TOOL_OPTIONS=-Dgetjobs.browser.executable=/usr/bin/chromium`。招聘网站登录和自动投递还需要可交互的浏览器环境。
- 更新服务前保留数据目录的备份。升级应用替换应用目录，升级名录替换索引文件，然后重启服务。

## 独立工作区（可选，试用）

使用独立入口 `GETJOBS_WORKSPACES_CONFIG=/绝对路径/users.json node desktop/isolated-web.cjs`。原有 `web.cjs` 单人模式保持不变。配置文件和数据根目录应由服务账号独占，放在静态资源和源码目录以外。

```json
{
  "root": "/srv/getjobs/users",
  "users": [
    {
      "id": "alice",
      "origin": "https://alice.example.org",
      "port": 8788,
      "accessKeyHash": "替换为该用户高熵随机访问密钥的 SHA-256 小写十六进制值",
      "sessionSecret": "替换为独立随机的 32 字节小写十六进制值"
    }
  ]
}
```

- 每个用户单独分配独立域名、端口和密钥。反向代理保留原始 Host，将该域名的整个根路径代理至对应的 127.0.0.1 端口，关闭缓存并限制登录请求频率。只公开 HTTPS 页面，禁止直接转发 Java 端口。用户在 `/access` 登录。撤销会话需轮换会话密钥并重启。
- 每个 ID 单独启动 Java 进程，数据库、浏览器配置、PDF 暂存和后台任务按目录分开。首次使用空目录，后续启动校验域名绑定。不要复用个人旧目录。共享研究服务和浏览器调试端口关闭。扫码和招聘网页仍需该用户可访问的独立图形会话。
- 此模式提供应用层隔离。同一系统账号、桌面和本机回环网络仍有共享权限。面向互不信任的用户，应为各用户分别部署单独容器或虚拟机，隔离网络、挂载和显示会话，分别运行单用户配置。上线前需验收跨账号访问、过期会话拒绝、重启和任务恢复。
- 扫描简历默认使用 Windows 本机 OCR，其他系统调用 Tesseract 的 chi_sim 和 eng 语言包。可用 `GETJOBS_TESSERACT` 指定受信任的可执行文件路径。无法识别的页需要手工核对。
