# 接口说明

除登录外，请求都带 `Authorization: Bearer`。身份只看这个会话。下面只列和演示、协作有关的路径。确认类接口都是先拿草案，再 `POST /api/actions/{actionId}/confirm`。模型没有确认接口。

## 登录和预约

| 方法 | 路径 | 作用 |
| --- | --- | --- |
| POST | `/api/auth/login` | 用户名和密码，返回 token |
| GET | `/api/labs/available` | 某整点起若干小时的空位 |
| GET | `/api/reservations/mine` | 当前用户的预约 |
| POST | `/api/actions/reservations` | 预约草案 |
| POST | `/api/actions/cancellations` | 取消草案，只能取消自己的 |
| POST | `/api/actions/repairs` | 报修草案 |
| POST | `/api/actions/{actionId}/confirm` | 确认。重复确认返回原业务号 |

预约体：`labCode`、`start`、`hours`、`people`。确认成功的 `businessNo` 以 `RSV` 开头。

## 实验协作

| 方法 | 路径 | 谁可以调用 |
| --- | --- | --- |
| POST | `/api/actions/experiment-plans` | 预约本人。体：`reservationNo`、`department`、`equipment`、`principle`、`steps` |
| POST | `/api/actions/results` | 预约本人、`ENGINEER`、`ADMIN`。体：`reservationNo`、`title`、`summary` |
| GET | `/api/collaborations?reservationNo=` | 预约本人、工程师、管理员。结果列表含数据库记录，以及该预约文件夹里同步下来的其他 `.md` |
| GET | `/api/engineer/plans` | 工程师和管理员。尚未开始、已确认、并且已有方案的预约 |
| POST | `/api/records/sync` | 登录用户。从私有仓库快进拉取。没配仓库时 `storageKind` 为 `LOCAL`，并说明如何配置 |

方案确认后的业务号以 `PLN` 开头，结果以 `RST` 开头。`leadStatus` 为 `ON_TIME` 或 `SHORT`。结果的 `storageKind` 为 `LOCAL` 或 `GIT`。

对话里对应的工具是 `prepareExperimentPlan` 和 `prepareResultShare`。它们只生成草案。

## 知识库

| 方法 | 路径 | 谁 |
| --- | --- | --- |
| POST | `/api/admin/knowledge/reindex` | 管理员 |
| GET | `/api/admin/knowledge/documents` | 管理员 |
| GET | `/api/admin/knowledge/search?q=&k=` | 管理员，`k` 为 4、5 或 6 |
| POST | `/api/chat` | 登录用户。每分钟 20 次，超过返回 429 |

## 还没接通时的返回

大文件对象存储的类是 `ObjectResultStorage`，调用会返回 `OBJECT_STORAGE_NOT_READY`。当前启动配置不会走到它。实验说明和分析文本走本机目录和私有 GitHub。
