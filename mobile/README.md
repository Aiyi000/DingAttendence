# 考勤系统移动端（uni-app 经典版钉钉小程序）

第一期：员工申请（请假 / 出差 / 补卡 / 加班）与部门排班（简化版）。PC 端（`frontend/`）
仍是主系统，移动端只做员工申请与部门排班；其余功能留在 PC 端。

## 技术路线

- uni-app **经典版**（Vue 3），不是 uni-app x。
- 钉钉小程序没有原生编译目标，走官方文档的变通办法：`package.json` 里
  `uni-app.scripts.mp-dingtalk` 以 `mp-alipay` 为基准（`UNI_PLATFORM=mp-alipay`，
  `define: MP-DINGTALK`），产物目录仍是 `mp-alipay`，再用支付宝开发者工具
  选“钉钉小程序”模式打开、关联钉钉开放平台创建的小程序应用（MiniAppId）后上传发布。
- 不用 Element Plus（小程序用不了），用 uni-app 自带组件 + uni-ui。
- 不要把任何密钥（AppKey / AppSecret）写进前端代码。

## 页面（5 个，见 src/pages.json）

| 页面 | 功能 | 接口（全部复用后端现有接口） |
|---|---|---|
| pages/login/index | 钉钉免登登录 | `dd.getAuthCode` → `POST /api/dingtalk/login`（后端待建，见下） |
| pages/my/index | 我的申请列表（年月筛选下拉） | `GET /api/approvals?scope=mine&page&size&month=YYYY-MM`（month 为空表示全部月份，按申请起止月份筛；下拉选项为全部月份 + 最近 12 个月） |
| pages/apply/index | 新建申请（请假/出差/补卡） | `POST /api/approvals`（字段照搬 PC 端 Leave.vue：请假 LEAVE + 年假/病假/事假/其他、出差 TRIP + 市内/异地、补卡 MAKEUP + 上班卡/下班卡 + 补卡日期/打卡时间；起止时间、时长自动计算、原因） |
| pages/pending/index | 待我审批列表（年月筛选下拉） | `GET /api/approvals?scope=pending&page&size&month=YYYY-MM`（同上） |
| pages/detail/index | 审批详情（通过/驳回） | `GET /api/approvals/{id}`、`POST /api/approvals/{id}/approve`、`/reject` |
| pages/schedule/index | 部门排班（简化版，仅部门负责人/管理员） | `GET /api/schedules/grid?groupId=all&year&month`（后端按部门自动限定）、`POST /api/schedules/grid`（整月保存 + operations 记录）；批量操作：按员工 ROW_FILL、按日期 COLUMN_FILL、复制上周 COPY_PREV_WEEK；查看为每人一张迷你月历 |

请求层 `src/utils/api.js` 照搬 PC 端 `frontend/src/api.js` 的思路：
token 放 `satoken` 请求头（裸 token，不加 `Bearer ` 前缀），401 清登录态回登录页。
接口基地址是相对路径 `/api`（见 `src/utils/config.js`）。

## 开发与编译

```bash
npm install
npm run dev:mp-dingtalk    # 开发模式（mp-alipay 基准）
npm run build:mp-dingtalk  # 发行编译，产物在 dist/build/mp-alipay/
npm run dev:h5             # H5 调试（/api 代理到 http://localhost:8080）
```

## 上线前必须做的事（联调清单）

1. **后端建 `POST /api/dingtalk/login`**（方案 §3.4 / §4）：入参 `{ code }`，
   后端用应用 token 换 userid、匹配 `Employee.userid`、签发 Sa-Token 会话。
   返回体做兼容解析即可（`{ token, user }` / `{ tokenValue }` / 裸 token 字符串都认）。
2. **改接口基地址**：小程序运行时没有代理概念，真机联调前把
   `src/utils/config.js` 的 `BASE_URL` 改成后端公网域名（如 `https://api.example.com`），
   并把该域名加到钉钉小程序的安全域名里。
3. **钉钉侧**：开发者后台创建企业内部小程序应用，拿到 corpId / AppKey / AppSecret /
   AgentId / MiniAppId，配安全域名与服务器出口 IP，申请 `qyapi_base`、
   `qyapi_get_member` 等权限；发布后管理员在管理后台设工作台可见范围。
4. **上传发布**：支付宝开发者工具选“钉钉小程序”模式打开 `dist/build/mp-alipay/`，
   关联 MiniAppId 后上传、发布。
5. **待办 + 工作通知**（方案第二阶段，后端做）：提交后给审批人创建钉钉待办，
   审批完成后更新待办状态并给申请人发 OA 工作通知（`eapp://` 跳回小程序审批页）。

## 已知限制

- 未做真机联调（无真实 AppKey/AppSecret）；`dd.getAuthCode` 只在钉钉容器内可用，
  非钉钉环境登录页会提示无法免登。
- 已支持请假（LEAVE）、出差（TRIP）、补卡（MAKEUP）、加班（OVERTIME）四种申请，审批流均为
  两步（部门负责人 → 人事）。
- 部门排班（简化版）已上线：三个批量操作 + 迷你月历查看，复用 `GET/POST /api/schedules/grid`，
  不做拖拽框选；入口只对部门负责人与管理员显示，人事（排班只读）与普通员工看不到入口。
