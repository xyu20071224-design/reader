DSH 阅读专用网关（Node ESM / Cordis，DSH 0.2.0-rc.2）

文件：tools/dsh-reading-gateway/gateway.mjs；测试：gateway.test.mjs（均相对仓库根）。
不安装第三方包。使用现有 DSH runtime、已配置的 provider 与默认模型；不创建 Agent、
不执行工具，不读取 DSH 凭据。只接受阅读解释 JSON，不依赖任何图书/样文白名单。

最快部署（由管理者在服务身份下执行；本文件不会修改服务器配置）：
1. 将 gateway.mjs 放到服务可读的绝对路径。用已安装的真实 dsh 命令启动 headless，
   加 --patch <临时覆盖文件>；不要假设 /opt 下存在另一个 runtime。覆盖内容：
     - id: headless-runner
       disabled: true
     - id: headless-startup
       disabled: true
     - insert:
         - id: reading-gateway
           name: /绝对路径/gateway.mjs
   保留当前能工作的模型/provider/auth配置；不要重建、猜测或导出模型凭据。
2. 创建专用于阅读接口的高熵 Bearer token 文件（32字节随机量的hex/base64url编码，
   32–256个字母/数字/_/-）。文件只允许服务身份或root所有，0400/0600，目录0700；
   不复用 TASK_API_TOKEN、SSH密码或模型key，不放命令行、日志、仓库或文档。
   使用 DSH_READING_GATEWAY_TOKEN_FILE=<私有文件绝对路径>；也支持 systemd 的
   LoadCredential=reading-gateway-token:<私有源文件>，此时自动读取
   $CREDENTIALS_DIRECTORY/reading-gateway-token。改token后重启该插件。
3. 直接安装随应用版本管理的同一份 UTF-8 可信提示资源（相对仓库根）：
   src/shared/src/main/resources/com/linguareader/shared/ai/reading-explanation-system.txt
   例如在部署前运行（目标是管理员选定的私有目录，勿覆盖其他文件）：
     install -m 0600 src/shared/src/main/resources/com/linguareader/shared/ai/reading-explanation-system.txt /私有目录/reading-system.txt
   设置 DSH_READING_GATEWAY_SYSTEM_FILE=/私有目录/reading-system.txt。不依赖验收样文，
   不把 user/书文/问题写进可信文件，不从客户端请求自动更新它。应用提示更新后，
   管理员部署相同版本的资源并重启插件。必须是常规文件，
   不允许组/其他人写入。客户端 system 会被覆盖；user 原文作为数据传给上游。
4. 设置 DSH_READING_GATEWAY_PORT=25201（示例，先确认可用；不设或0为临时随机端口）。
   只绑定127.0.0.1；只输出 ready port=<数字>，不输出token、URL、书文、回答或堆栈。
   可复用已验证的 systemd-run 服务身份、EnvironmentFile 与临时 Cordis patch；
   UnsetEnvironment=TASK_API_TOKEN。外部访问交给管理员已有HTTPS反代；勿直接公网绑定。
   反代公开 /reading-ai/v1/models 与 /reading-ai/v1/chat/completions，分别转发内部/v1/*，
   并保留Authorization；关闭请求体、
   响应体及认证头日志，读取超时至少240秒。不要为此覆盖现有站点/服务配置。

生产部署脚本与精确路径见 tools/dsh-reading-gateway/DEPLOY.txt。
应用配置：协议 openai-completions，base URL=<HTTPS站点地址>/reading-ai/v1，model取鉴权后的
GET /v1/models中当前默认model id，key填写独立阅读token。客户端可用 max_tokens=16384、
240秒read timeout；网关默认16384、允许1–32768，temperature原样传给DSH，总时限215秒。
GET模型列表只读当前本地选择，不访问供应商。每次请求固定使用当前默认provider/model；
更改默认模型后客户端应刷新列表。

边界：只接受POST的两条string消息（system,user），user须为当前引擎产出的domain、
question、anchor、scope、materialPolicy、allowPhilosophicalInference、evidenceSources、
contextOnlyNotEvidence、previousQuestionsOnlyNotEvidence JSON。选区<=4000字；问题<=2000；
上下文<=1800；历史<=4条、各800。来源允许空标题，不另设来源数、材料字数或元数据长度
上限；含全部JSON和转义的HTTP请求<=1MiB，模型正文UTF-8<=1MiB，是明确资源边界。
模型id必须匹配默认选择；stream仅可false。不接受tools/functions/tool_choice及其他字段。
单并发、最多16连接、30秒上传超时；客户端断开/超时/插件dispose会中止上游并关闭监听。

错误：401 invalid_api_key=阅读token无效；429 gateway_busy=服务忙、upstream_rate_limit=上游限流；
502 upstream_auth=服务端模型凭据问题、upstream_max_tokens=输出预算用尽（不伪装成完整回答）、
upstream_tool_call=模型试图返回工具；504 request_timeout/upstream_timeout=超时。
Retry-After=1仅用于gateway_busy；不承诺上游quota或限流会在一秒后恢复。
错误只返回固定类别。JSON模式依靠可信system提示，DSH核心无response_format等价参数；
网关不修改模型文本，应用原有JSON解析/重试/引文校验继续生效。

本地验证（不会调用真实模型）：
  node --check tools/dsh-reading-gateway/gateway.mjs
  node --test tools/dsh-reading-gateway/gateway.test.mjs
测试含与既有样文无关的两种选段、鉴权、参数保留、超限、工具拒绝、上游错误、并发和关停。
