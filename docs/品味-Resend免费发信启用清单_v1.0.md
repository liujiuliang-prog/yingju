# 品味 · Resend 免费发信启用清单 v1.0（已作废）

> ⛔ **本清单已于 2026-12-20 作废，请勿照此执行。** 原因：实测 Resend 拒绝添加 `truegrid.cc.cd`——
> 报错 "We don't allow free public domains"（`.cc.cd` 属免费公共域名，行业通例换 ESP 也绕不过）。
> PM 已拍板：**放弃真发信、长期维持 dev_code 内测**（见 `docs/品味-找回密码安全机制定稿_v1.1.md` §4、
> 待优化列表 OPT-018）。下文的域名验证/写 KV 步骤**全部停止执行**；尤其**不要写 `mail_api_key` 到 KV**
> （写了即切生产态、dev_code 失效，而发信仍 403，会卡死）。本文件仅留档说明为何放弃。
>
> --- 以下是作废前的原始内容，仅供将来"购买付费正规域名后恢复真发信"时参考 ---
>
> PM 拍板（2026-12-20）：采用 **Resend 免费版**作为找回密码验证码的真实发信通道。
> 目的：把"注册 → 验证域名 → 创建 key → 写 KV → 端到端验证"整理成可照做清单。
> 本清单是这一操作的执行依据；代码侧已于 v1.11 加固，无需再改代码。

---

## 0. 先看清一个切换点（最重要）

代码用 **"KV 里有没有 `mail_api_key`"** 判断内测态 / 生产态：

| 状态 | KV `mail_api_key` | 验证码如何到达用户 |
|---|---|---|
| 内测态（当前） | 未配置 | 接口直接回传 `dev_code`，前端自动填入 |
| 生产态（配好后） | 已配置 `re_...` | 走 Resend 发邮件；**`dev_code` 永不回传** |

**所以：写入 KV 那一刻 = 切生产态，内测的 `dev_code` 立即消失。**
务必按下面顺序做——**先确认真发信能到，最后才写 KV**。否则会出现"既发不出信、又拿不到码"的卡死。

---

## 1. 分工

| 步骤 | 谁做 | 说明 |
|---|---|---|
| ① 注册 Resend 账号 | **PM** | 需 Resend 账号，我方不持有 |
| ② 验证域名 + 配 DNS | **PM** | 域名 `truegrid.cc.cd` 在 Cloudflare 托管，加几条 DNS 记录 |
| ③ 创建 API Key | **PM** | 拿到 `re_...`，保管好 |
| ④ 写 KV（`mail_api_key` / `mail_from`） | **散人**（有 Cloudflare 权限）或 PM | 此步切生产态，最后做 |
| ⑤ 端到端真发验证 | **散人** | 用真实邮箱走一遍找回密码，确认收到验证码 |
| 加固代码 / 清单 / 排查 | **liu** | v1.11 已完成，验证时配合 |

---

## 2. 具体步骤

### ① 注册 Resend（免费）
打开 <https://resend.com> 注册。免费额度 **3,000 封/月、100 封/天、3 个自定义域名**，验证码场景绰绰有余，不花钱、不用绑卡。

### ② 验证发送域名 `truegrid.cc.cd`
1. Resend 控制台 → **Domains** → **Add Domain** → 填 `truegrid.cc.cd`（根域名，与代码默认发件人 `no-reply@truegrid.cc.cd` 一致）。
   - 若想用子域名（如 `mail.truegrid.cc.cd`），需同步改 KV `mail_from` 为该子域名下的地址，否则 403 域名不匹配。本清单按根域名走，最省事。
2. Region 选默认即可。
3. 在 **Records** 页会给出确切 DNS 记录，逐条抄到 Cloudflare DNS（域名已在 Cloudflare 托管）：
   - **DKIM**：2 条 CNAME 记录（值由 Resend 生成，以页面显示为准）
   - **SPF / 返回路径**：MX 或 CNAME + TXT 记录（以页面显示为准）
   - ⚠️ **CNAME 记录在 Cloudflare 必须设为"仅 DNS"（灰云），不能开代理（橙云）**，否则验证不过。
4. 等验证通过：通常 15 分钟内，最坏 72 小时。可用 <https://dns.email/> 查记录是否生效；超 72 小时点 **Restart verification**。
5. 验证通过后，建议在 Resend 控制台用 **Send test email** 发一封到自己邮箱，确认通路正常——**这一步不涉及我们代码，先在这里把发信验证通**。

### ③ 创建 API Key
Resend → **API Keys** → **Create**，权限选 **Sending access**，复制生成的 key（`re_...`）。妥善保管，不要贴到公开 Issue。

### ④ 写入 KV（切生产态，最后做）
KV namespace id：`fb1a47682abb475cba766bab183d9447`（binding `KV`，即现有快照命名空间，无需新建）。

**方式 A · Cloudflare Dashboard（推荐，最直观）**
Cloudflare → Workers & Pages → KV → 该 namespace → **Add entry**：
- key：`mail_api_key`，value：`re_xxx`（上一步的 key）
- key：`mail_from`，value：`品味 <no-reply@truegrid.cc.cd>`（可选，代码已有默认值）

**方式 B · wrangler CLI（有 Cloudflare 凭证时）**
```bash
npx wrangler kv key put --remote --namespace-id fb1a47682abb475cba766bab183d9447 mail_api_key "re_xxx..."
npx wrangler kv key put --remote --namespace-id fb1a47682abb475cba766bab183d9447 mail_from "品味 <no-reply@truegrid.cc.cd>"
```
> 首次用 wrangler 需 `npx wrangler login`；或在有 `CLOUDFLARE_API_TOKEN` 的环境执行。

### ⑤ 端到端真发验证（散人）
1. 用一个**真实能收信的邮箱**（任意免费邮箱作收件箱即可——收件用免费邮箱没问题，发信才是 Resend）在 APP/网页走一遍找回密码。
2. 确认收到标题为「**品味 · 重置密码验证码**」的邮件，6 位码在 10 分钟内可用。
3. 用该码完成重置 → 自动登录 → 新密码可登录、旧密码失效。
4. 顺带确认：此时 `dev_code` 已不再回传（生产态生效）。

---

## 3. 代码侧现状（无需改动）

- 发信实现：`_send_temp_password` 用 `fetch` 调 `https://api.resend.com/emails`（Worker 内 HTTP，不依赖 SMTP，免费邮箱 SMTP 用不了的原因就在这）。
- 发件人：`mail_from` KV，默认 `品味 <no-reply@truegrid.cc.cd>`。
- 生产判据（v1.11 加固）：`mail_key_set = bool(KV.get("mail_api_key"))`；配 key 后无论发信成败都不回传 `dev_code`，堵死"Resend 故障 → 任意重置"漏洞。
- 邮件主题/正文已是重置语义（v1.0 改过），无需再改。

---

## 4. 回退

若真发验证失败且需临时回到内测：删除 KV 中的 `mail_api_key` 即回到内测态、`dev_code` 恢复回传。但注意别在真实用户已开始依赖重置功能时回退。
