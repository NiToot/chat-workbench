# 智聊工作台 · Chat Workbench

面向团队的自托管 AI 对话应用。用户可以从微信服务号进入对话页，也可以在电脑上扫码登录。管理员可以为不同岗位配置助手，管理游客额度和模型接口，并按请求排查调用失败的原因。

[本地启动](#本地启动) · [完成第一次对话](#完成第一次对话) · [接入微信](#接入微信) · [部署与配置](#部署与配置) · [常见问题](#常见问题) · [开发与测试](#开发与测试)

> **第一次使用，建议先走游客流程。** 本地默认使用 H2，不需要先配置微信或 PostgreSQL。要收到真实回复，需要一个支持 Responses 流式输出的模型接口、可用的模型 ID 和 API 密钥。

## 可以做什么

| 场景 | 使用方式 |
| --- | --- |
| 日常对话 | 选择仓管、开发、物流或财务助手，查看流式回复、Markdown 表格和代码块。内置助手根据提供的资料回答，不直接操作业务系统。 |
| 管理会话 | 搜索、置顶、重命名或删除会话。手机上可左右滑动会话，桌面端可点 `···`。支持导出与恢复本机记录。 |
| 维护助手 | 在后台编辑提示词、启停助手并查看版本历史。已有会话保留原版本，需要新配置时可新建会话。 |
| 控制用量 | 单独开放游客入口，指定可用助手、累计轮数、每分钟请求上限及全站游客每日请求上限。 |
| 排查调用 | 按状态和助手筛选请求，展开查看模型、耗时、用量及主备接口尝试顺序。后台不提供聊天正文回放。 |

## 本地启动

准备 JDK 17、Maven 3.9、Node.js 22 和 npm。以下示例用 Apache `htpasswd` 生成管理员密码哈希。若已有本地 bcrypt 工具，也可以直接生成哈希并写入后端进程的 `ADMIN_PASSWORD_HASH`。

在包含本文件的目录打开两个终端。后端与前端分别占用 `8080` 和 `5173` 端口。

### 终端一 · 启动后端

项目没有默认管理员密码。选择一组命令执行，在 `htpasswd` 提示时输入并确认自己设置的密码。命令只将 bcrypt 哈希传给后端。**登录后台时输入原密码**。

**Windows PowerShell**

```powershell
Set-Location src/backend
mvn verify
$entry = htpasswd -nBC 12 admin | Where-Object { $_ -like 'admin:*' }
$env:ADMIN_PASSWORD_HASH = $entry -replace '^admin:', ''
java -jar target/assistant-demo-0.1.0.jar
```

**Linux 或 macOS · Bash**

```bash
cd src/backend
mvn verify
entry=$(htpasswd -nBC 12 admin)
export ADMIN_PASSWORD_HASH="${entry#admin:}"
java -jar target/assistant-demo-0.1.0.jar
```

打开 [后端健康检查](http://127.0.0.1:8080/api/health)。全新环境应看到以下结果。

```json
{"status":"ok","providerMode":"unconfigured"}
```

`ok` 表示后端可访问数据库。`unconfigured` 表示尚未配置模型，接下来可以登录后台。环境变量只在当前终端及其子进程中生效，新终端启动时需重新提供哈希。

### 终端二 · 启动前端

```sh
cd src/frontend
npm ci
npm run dev -- --port 5173 --strictPort
```

| 本地入口 | 用途 |
| --- | --- |
| [管理工作台](http://127.0.0.1:5173/admin) | 首次配置模型和游客权限 |
| [AI 对话](http://127.0.0.1:5173/chat) | 选择助手、发起对话 |
| [隐私与记录保存说明](http://127.0.0.1:5173/privacy) | 了解身份、聊天记录和备份的处理方式 |

请使用链接中的 `127.0.0.1`。后端会校验浏览器的请求来源，换成 `localhost` 或其他端口时需同步修改 `APP_ORIGIN`。

## 完成第一次对话

1. 进入 **管理工作台 → 模型平台配置**。填写供应商提供的模型 ID、HTTPS API 地址和 SK 密钥。核对页面上的“实际请求地址”，再点 **保存并测试主接口**。测试会发送一次真实请求，可能产生费用。
2. 进入 **游客体验**，勾选 **开放游客体验**，在“允许游客使用的助手”中至少选择一个已启用的助手，例如“开发助手”，点击 **保存游客配置**。
3. 打开或刷新 [AI 对话](http://127.0.0.1:5173/chat)，点击 **先体验 10 轮**。按钮显示的轮数随配置变化。选择“开发助手”，发送“请用表格比较 HTTP 401 和 403”。
4. 确认回复逐步出现并正常结束。回到后台 **调用元数据**，检查该条请求的状态和耗时。后台连接测试只验证所选接口，实际对话还能验证助手权限和流式传输。

### 模型地址怎么填

下面是地址拼接示例，使用时请换成自己的服务地址。系统会补齐 `/responses`，版本路径由供应商决定。

| 输入的 API 地址 | 后端实际请求地址 |
| --- | --- |
| `https://api.example.com` | `https://api.example.com/responses` |
| `https://api.example.com/v1` | `https://api.example.com/v1/responses` |
| `https://api.example.com/v1/responses` | `https://api.example.com/v1/responses` |

接口需支持 Bearer 鉴权、`text/event-stream` 和 Responses 事件，如 `response.output_text.delta` 与 `response.completed`。仅支持 `/chat/completions` 的接口无法直接使用。地址中不要包含账号、密码、查询参数或片段。

可配置 **1 个主用接口和最多 4 个备用接口**。各接口分别配置密钥，共用同一个模型 ID。连接失败、连接超时、TLS 握手失败，或收到 HTTP 401、403、429、5xx 时，服务会按顺序尝试备用接口。成功响应开始后若中断，系统不会切换接口重新生成。请只添加允许接收相同对话内容的服务商。

### 游客如何计次

游客体验默认关闭。开启后，初始配置为每个游客身份累计 10 轮、每分钟最多 6 次请求、全站游客每天最多 1,000 次请求。成功回复和已输出部分内容的回复计入额度，明确失败且没有输出时释放额度，结果未知时可能暂时占用额度。

计次依据是浏览器中的游客身份。新建或删除会话不会重置次数。更换浏览器或清除 Cookie 可能产生新身份，因此该额度不能保证每个自然人只体验一次。

## 接入微信

手机和电脑共用同一个服务号的网页授权。手机在微信内打开链接，电脑展示本站生成的临时二维码，由手机微信授权并确认。当前实现使用 `snsapi_base`，通过服务号 AppID 和 OpenID 识别本地账号，不获取昵称或头像。

准备具备网页授权权限的服务号，以及已部署前后端的公网 HTTPS 站点。假设站点为 `https://chat.example.com`，请将下表中的示例域名统一替换为实际域名。

| 配置位置 | 示例值或操作 |
| --- | --- |
| 服务号后台 → 网页授权域名 | `chat.example.com`。只填域名，单独配置 JS 接口安全域名无法代替网页授权域名。 |
| 服务号菜单 → 跳转网页 | `https://chat.example.com/chat` |
| 后端 `APP_ORIGIN` 和 `WECHAT_PUBLIC_ORIGIN` | 都填 `https://chat.example.com`，结尾不加斜杠 |
| 后端 `WECHAT_APP_ID` | 上述服务号的 AppID |
| 后端 `WECHAT_APP_SECRET_FILE` | 服务器上仅含 AppSecret 的文件路径，如 `/run/secrets/wechat-app-secret` |
| 后端自动生成的回调地址 | `https://chat.example.com/api/auth/wechat/callback`，反向代理须保留完整路径和查询参数 |

更新环境变量并重启后端后，分别验证两条路径。

- **手机微信** — 从菜单进入，点“同意并使用微信登录”。授权后应回到对话页，页面不显示游客剩余额度。
- **电脑浏览器** — 打开 `/chat`，使用手机微信扫描二维码，核对站点和两端校验码，再点“确认登录这台电脑”。二维码有效期为 2 分钟，过期后需刷新。

管理员通过 `/admin` 单独登录。微信和游客登录都不会授予管理权限。

## 部署与配置

[环境变量示例](.env.example) 用于查阅变量名。应用不会自动加载该文件。请通过启动终端、服务管理器或容器向后端注入配置，勿将密钥写入前端构建变量。

| 配置项 | 何时设置 | 说明 |
| --- | --- | --- |
| `ADMIN_PASSWORD_HASH` | 每次启动 | 必填，使用完整的 bcrypt 哈希，不含 `admin:` 前缀 |
| `APP_ORIGIN` | 更改访问地址时 | 包含协议、主机和非默认端口，不含路径。默认 `http://127.0.0.1:5173` |
| `PORT` / `API_PROXY_TARGET` | 修改开发端口时 | 前者是后端监听端口。后者供 Vite 开发服务器使用，默认指向 `http://127.0.0.1:8080` |
| `AI_ENDPOINT` / `AI_MODEL` / `AI_API_KEY` | 可选 | 后台首次保存前可用这组三项初始化模型。后台保存后，数据库配置优先 |
| `PROVIDER_KEY_FILE` | 持久化模型配置时 | 默认 `.runtime/provider.key`，首次加密保存密钥时生成。生产环境应指定持久化路径 |
| `SPRING_PROFILES_ACTIVE` | 生产部署 | 默认 `local` 使用 H2。设置为 `prod` 后使用 PostgreSQL 和安全 Cookie |
| `DB_URL` / `DB_USERNAME` / `DB_PASSWORD` | `prod` 必填 | JDBC 地址、数据库用户及密码。首次部署使用独立空库，Flyway 启动时执行迁移 |

### 生产部署要点

1. 在 `src/backend` 执行 `mvn verify`，将 `target/assistant-demo-0.1.0.jar` 交给服务管理器运行。配置 HTTPS 的 `APP_ORIGIN` 和生产环境变量，限制后端端口的外部访问。
2. 在 `src/frontend` 执行 `npm ci` 和 `npm run build`，将 `dist/` 内容发布到站点根目录。让 `/chat`、`/admin`、`/privacy` 和 `/wechat/confirm` 等前端路由回退到 `index.html`。
3. 在同一站点把 `/api/` 原样转发到后端。为 `/api/chat/stream` 关闭代理响应缓冲，并保证读取超时足以覆盖模型生成。检查 `/api/health` 返回 JSON，随后完成一次真实对话验证。

### 数据与备份

| 位置 | 保存和传输的内容 |
| --- | --- |
| 当前浏览器 | 聊天记录保存在 IndexedDB，草稿保存在本地存储。更换设备不会自动同步。可从“历史与备份设置”导出明文 JSON，请妥善保管。 |
| 应用数据库 | 保存账号标识、助手版本、游客用量、模型配置和请求元数据。后台没有用于恢复聊天正文的副本。 |
| 模型服务 | 每次发送时，后端向所选接口传递助手提示词、问题与必要上下文。服务商如何留存数据取决于其自身设置和条款。 |

后台保存的 API 密钥使用 AES-GCM 加密。备份数据库时还需单独保管对应的 `PROVIDER_KEY_FILE`。只恢复数据库而丢失加密密钥，会导致已保存的模型凭据无法解密。

## 常见问题

| 现象 | 优先检查 |
| --- | --- |
| 启动时报 `LOCAL_SECRET_CONFIGURATION_REQUIRED` | 确认启动 Java 的终端已设置 `ADMIN_PASSWORD_HASH`，值为完整 bcrypt 哈希。 |
| 首次进入显示“暂时无法登录” | 新环境默认关闭游客体验。先到 `/admin` 开放游客并勾选助手，或完成微信授权配置。 |
| 登录或保存时报 `ORIGIN_REJECTED` | 对照浏览器地址栏和 `APP_ORIGIN`，检查协议、主机名和端口。 |
| 微信提示 `10003` | 核对发起授权的服务号 AppID、网页授权域名，以及回调地址中的实际主机名。 |
| 保存模型后旧会话无法继续 | 点击“更新助手列表”，再选择“用最新设置开始新会话”。 |
| 前台提示“结果未知” | 先点“查询服务器状态”，确认调用结果后再决定是否重发。状态查询无法补回未收到的回复正文。 |

## 开发与测试

后端使用 Spring Boot 3.5、Spring JDBC 和 Flyway。前端使用 Vue 3、TypeScript 和 Vite。

| 目录 | 内容 |
| --- | --- |
| [后端源码](src/backend/src/main/java/org/example/workbench/) | 登录、权限、助手版本、模型调用、用量统计 |
| [数据库迁移](src/backend/src/main/resources/db/migration/) | H2 和 PostgreSQL 使用的版本化 SQL |
| [前端源码](src/frontend/src/) | 对话页、管理端、微信登录和本机存储 |
| [后端测试](src/backend/src/test/java/org/example/workbench/) · [前端单测](src/frontend/tests/) · [浏览器测试](src/frontend/e2e/) | 接口、数据隔离和页面交互用例 |

| 工作目录 | 命令 | 检查内容 |
| --- | --- | --- |
| `src/backend` | `mvn verify` | 后端测试与 JAR 打包 |
| `src/frontend` | `npm ci` | 按锁文件安装依赖 |
| `src/frontend` | `npm test` | Vitest 单元测试 |
| `src/frontend` | `npm run build` | TypeScript 类型检查与生产构建 |
| `src/frontend` | `npx playwright install chromium webkit` | 首次运行浏览器测试前安装引擎 |
| `src/frontend` | `npm run test:e2e` | 本地端到端测试，使用端口 `4173` |
| `src/frontend` | `npm run test:compat` | Chromium 和 WebKit 兼容性测试，使用端口 `4180` |

使用本机 Chrome 时，可通过 `PLAYWRIGHT_CHROME_PATH` 指定可执行文件。浏览器测试使用隔离的接口数据。真实微信授权、模型连接和 iOS、Android 微信输入法行为需要单独验证。

## 来源与许可

内置助手基于 [agency-agents](https://github.com/msitarzewski/agency-agents) 的角色定义。仓库保留了[来源、适配说明与校验值](agents/SOURCES.md)以及[上游 MIT 许可证](src/backend/src/main/resources/agents/upstream/LICENSE)。

上游 MIT 许可仅适用于对应角色资源。**本项目自有代码尚未指定开源许可证。**
