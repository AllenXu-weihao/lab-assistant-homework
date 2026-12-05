# 校园实验室助手

本机演示用 Windows 上已经安装的 MySQL 8 和 Redis。不使用 Docker，不使用本地 Ollama。

## 关掉后端

只停 8080 上的后端，MySQL 和 Redis 继续留着：

```powershell
$hit = Get-NetTCPConnection -LocalPort 8080 -State Listen -ErrorAction SilentlyContinue | Select-Object -First 1
if ($hit) { Stop-Process -Id $hit.OwningProcess -Force }
```

## 冷启动

电脑重启，或者后端、前端已经退出，双击本目录的 `冷启动.bat`。提交文件夹根目录也有同名文件。不要双击 `冷启动.ps1`，那个只会用记事本打开。

脚本会问兼容模式地址和百炼密钥。只演示预约就一路回车。密钥输入时不显示，也不写进仓库。然后它调用 `deploy\start-windows.ps1`，检查 3306、6379、8080、5173，缺哪个启动哪个。MySQL 或 Redis 已经在监听时直接复用。8080 上如果还有旧后端，脚本不会替换它，先按上一节关掉。

## 换一台电脑

同一份文件夹可以在另一台 Windows 上跑。双击脚本里原来写死的是这一台电脑的 JDK、Maven 和 MySQL 路径，换机器不要手改业务代码。先双击 `检查并部署.bat`，或执行：

```powershell
powershell -ExecutionPolicy Bypass -File deploy\check-and-deploy.ps1
```

选 `1` 只检查工具链。选 `2` 会在检查通过后创建数据库（库里还没有表时才导入种子）、写出 `deploy\machine.local.ps1`，并启动 MySQL、Redis、后端和前端。已有预约不会被删掉。详细步骤、缺什么、脚本不会做什么，见 `docs\跨电脑部署.md`。

- 页面：http://127.0.0.1:5173/
- 健康检查：http://127.0.0.1:8080/api/health
- 账号密码都是 `Lab@123456`
- `student01` 已通过培训，`student02` 未通过，`admin01` 是管理员

数据库用户 `lab` / `labpass`，库名 `lab_assistant`。要回到没有预约的种子数据：

```powershell
powershell -ExecutionPolicy Bypass -File deploy\reset-database.ps1
```

这会删除已有预约。

## 模型

预约按钮不需要密钥。知识库嵌入和对话模型需要在启动后端之前设置环境变量，名字见 `deploy\.env.example`：

- `OPENAI_COMPAT_BASE_URL`
- `OPENAI_COMPAT_API_KEY`
- `OPENAI_COMPAT_CHAT_MODEL`
- `OPENAI_COMPAT_EMBED_MODEL`

没有密钥时，重建索引记为失败，对话走本地规则并说明未接入对话模型。不要把密钥写进这个仓库。

## 初始化数据库和知识库

`database\schema.sql` 建表，`database\seed.sql` 写入三间实验室和三个账号。`reset-database.ps1` 会按这个顺序执行。

知识笔记放在 `knowledge\`，五篇已发布制度。管理员登录后点「重建知识库索引」。索引完成的标志是接口返回成功，并且 `backend\data\vector-store-p1.json` 已生成。没有嵌入密钥、基地址和嵌入模型名时，这一步记为失败，不会产生向量。

## 跨院系来本组做实验

整间预约规则不变，设备不单独占一个小时。来访同学在已确认的预约上准备实验方案，写院系、设备、原理和步骤。开始前不少于 48 小时记为 `ON_TIME`，不足则仍可提交，但标成 `SHORT`。确认后 `engineer01` 和 `admin01` 能在「待做实验」里看到。密码同样是 `Lab@123456`。

做完后任何一方可以准备结果说明。确认后写进本机 `backend\data\results\{预约编号}\`。要两边离开这台电脑还能看到，双击 `初始化实验记录仓库.bat`，填一个 Private 的 GitHub 地址。冷启动之后，确认记录会 `git push`，另一边在页面上点「同步私有仓库」。令牌不要写进仓库。大文件对象存储还没接，类留在 `ObjectResultStorage`。

## 完成一次预约

按 `docs\demo.md`。学生登录后，查下一个工作日 14:00 的空位，准备 LAB-A301 的草案，在卡片上确认。确认成功后右侧列表出现 RSV 编号。

## 测试

`tests\run-business.ps1` 覆盖规则、跨用户和二十人并发。`tests\run-rag.ps1` 用三十题比较 K=4 和 K=6。`tests\run-agent.ps1` 走拒答、旧版本、缺字段、草案、假确认、报修和取消。数字以 `tests\results-*.json` 和 `docs\实验报告.md` 为准，不要另写一份没跑过的命中率。

## 已知限制

- 没有 `OPENAI_COMPAT_API_KEY` 时，对话仍走关键词，并在句末说明未接入对话模型。
- 密钥、基地址和 `OPENAI_COMPAT_CHAT_MODEL` 都有时，由模型选择工具，不再走关键词。模型没有确认工具。
- 没有嵌入密钥时，制度检索不可用。关键词分支不能算向量检索。
- 页面能准备预约、取消和报修。确认按钮在草案卡片上，对话本身不能把记录写成已确认。
- 页面和接口只监听 `127.0.0.1`，别的电脑浏览器不能直接打开这台机器上的页面。
- 换电脑用 `deploy\check-and-deploy.ps1`。它不下载 JDK、Maven、MySQL、Redis 或 Node，缺了就停。仓库里没有 `docker-compose.yml`。
