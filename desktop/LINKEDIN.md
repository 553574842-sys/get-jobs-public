# 领英 Easy Apply

新增模块使用现有 Java 21、Spring Boot、Playwright 和 SQLite，无额外 Python 服务。

## 使用

1. 在侧栏打开「领英」，填写岗位关键词、地区和每日成功上限。初始条件留空，上限默认 20，独立于 Boss 的定时与额度。
2. 上传真实 PDF 简历。本模块接受未加密、2 MB 以内、1–20 页的 PDF。
3. 点击「打开领英登录」，在独立 Chrome 窗口手动登录，再点击「检查登录」。应用启动时不创建领英浏览器或访问领英。
4. 默认逐份审核；填写完整后在浏览器检查内容，点击「确认提交这一份」。选择并保存「自动提交填写完整的申请」后，完整申请会自动发送。
5. 遇到未知问题会暂停。使用页面问题原文保存真实答案，再继续；选项题按选项原文匹配。也可手动填写或跳过。
6. 成功提示出现后才计数。点击提交后结果不明确，会阻止后续自动投递，需在领英核实后更新该记录。

每天按北京时间累计成功次数，跨重启保留；达到上限停止。当前模块需手动开始，没有接入 Boss 的上午 10 点自动化。企业官网申请会跳过。验证码、登录失效、平台额度与账号限制均需人工处理或等待平台恢复。

## 数据与边界

- SQLite 表：`linkedin_config`、`linkedin_applications`，自动创建，不修改其他平台配置。
- 当前数据目录下 `data/linkedin/` 保存独立登录资料和 `resume.pdf`。答案与记录保存在本机数据库。不要分发个人数据库或浏览器资料。
- 提交前先持久化 `submitting`；出现断线或进程中断时保留待核实状态，防止盲目重试。只有确认成功的申请计入上限；核实跨天申请时保留原提交日期。
- 基于角色、标签、ARIA 与有限的旧版选择器定位，支持开放式 Shadow DOM。未识别的页面、关闭式 Shadow DOM、自定义复杂字段会暂停或跳过；仍需登录真实账号后验证当前领英页面。
- 每轮最多检查 10 个搜索结果页；正常结束后等待用户再次开始，不持续刷新或循环抢投。
- LinkedIn 限制第三方自动化，账号可能受限：[官方说明](https://www.linkedin.com/help/linkedin/answer/a1341543)。不处理或绕过安全验证和平台限制。

## 参考与许可

流程组织参考 [AutoApply](https://github.com/AbhishekMandapmalvi/AutoApply) 的搜索、填写、审核、提交、记录结构；未知答案处理参考 [GodsScion/Auto_job_applier_linkedIn](https://github.com/GodsScion/Auto_job_applier_linkedIn)；页面兼容思路参考 [IliyaBrook/Chrome-linkedin-applier](https://github.com/IliyaBrook/Chrome-linkedin-applier) 的语义定位与开放式 Shadow DOM 说明。

本模块为独立 Java 实现，未复制上述项目源代码。第三个项目使用非商业许可，未将其扩展代码加入本项目。前两个当前源码采用 MIT；GodsScion 的较早版本另有 AGPL 历史，需按所用版本核查许可。

## 离线验证

`GETJOBS_BROWSER_TEST=1` 时运行 `gradlew test --tests 'com.getjobs.worker.linkedin.*'`。浏览器测试拦截所有网络请求，覆盖多步表单、未知答案、单选/下拉、开放式 Shadow DOM、真实成功提示与结果不明、逐份确认、暂停继续和持久化每日上限，不向真实岗位发送申请。
