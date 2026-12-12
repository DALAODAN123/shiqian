# 拾签 1.3.2

安卓安装包在 [Releases · v1.3.2](https://github.com/DALAODAN123/shiqian/releases/tag/v1.3.2)（[Shiqian-1.3.2.apk](https://github.com/DALAODAN123/shiqian/releases/download/v1.3.2/Shiqian-1.3.2.apk)），可从 v1.3.1 覆盖升级。应用标识为 cn.shijian.shiqian，最低 Android 7.0，使用手机的 Android System WebView，仅申请联网权限。升级时直接安装新包，保留原来的应用数据。

## freegg 余额

在「查看额度」里点 freegg 右侧的刷新图标即可重新读取余额。若提示需要登录，点站名在拾签里登录，然后点「刷新额度」。1.3.2 兼容仪表盘中「剩余额度」旁边显示账户状态的布局，读取下一行金额。金额仍在加载或多个读数不一致时，保留上次读数和时间，不使用旁边的消耗金额。

## AgentRouter 地址、查额与重登

1.3.0 只识别完整的默认登录网址，手动填写首页或备用地址会导致额度列表缺项。1.3.1 按 HTTPS 域名识别 agentrouter.org 和 ps.air-outer.com。已添加的首页、控制台地址和旧按钮文字均可继续保留。

- 首页的 AgentRouter 站点下方有「自动重登设置」和「查本站额度」。也可在「查看额度」里点该站「重登设置」。
- 「查本站额度」打开当前域名的网页账户。首次需要在拾签里完成网页登录，再点「刷新额度」。单独查额不会使用自动重登的密码。
- 要切换域名，点站点右侧「⋯」→「选择 AgentRouter 地址」。若已删除站点，可从「查看额度」→「添加 AgentRouter」恢复。
- 两个入口各自读取网页余额。只能为一个域名开启自动重登，切换地址不会迁移密码或余额。请先确认信任设置窗口中显示的域名，再输入对应账号。页面外观相同不代表能验证两个地址由同一方运营。

## ChatflowsAI 与剩余额度

- 原来手动添加的 [ChatflowsAI 每日签到](https://ai.chatflowsai.com/custom/daily-checkin) 会沿用已有站名和记录。首次升级会修正末尾的中文句号，并将常见的手填签到文字切换为自动识别。没有添加过该域名时会补上预设，以后主动移除不会再自动添加。若之前填了其他自定义路径，可编辑为上面的链接，清空按钮文字。
- ChatflowsAI 每轮从北京时间 12:00 开始，次日中午前依然属于同一轮。开启「每日首开签到」后，中午重置后第一次打开或返回应用时只补跑需要检查的站点。
- 首页点「查看额度」→「刷新全部额度」可更新七个内置站点的网页账户余额，点行末图标可以单独刷新，点站名打开网页。成功后首页显示金额与上次读取时间，点「隐藏金额」可在首页和额度列表同时隐藏。各站额度独立显示。OpenMinds 在站点提供分项时显示每日和永久两部分。
- 刷新额度不会主动提交签到、自动重登或改动签到进度。访问 freegg 仪表盘可能触发站点自己的访问奖励。AgentRouter 显示的是拾签内网页登录的账号，可能与自动重登账号不同。若提示需登录，点站名完成登录后再点「刷新额度」。
- 余额和时间保存在手机上。网络异常时仍可在额度页查看上次数据，登录过期后清除该站的旧金额。签到成功后会尝试读取最新余额，余额查询失败不影响已确认的签到。

1.3.0 版界面示例（模拟数据）　[额度页](https://github.com/DALAODAN123/shiqian/releases/download/v1.3.0/shiqian-1.3.0-balance.png) · [首页](https://github.com/DALAODAN123/shiqian/releases/download/v1.3.0/shiqian-1.3.0-home.png) · [签到结果](https://github.com/DALAODAN123/shiqian/releases/download/v1.3.0/shiqian-1.3.0-result.png)

## 第一次使用

1. 若要启用 AgentRouter 的邮箱或用户名重登，点该站下方「自动重登设置」，只在手机的原生设置窗口中输入自己的账号和密码，点「保存并开启」。不启用时仍可在站点内手动重登。
2. 点「一键签到」并保持拾签在前台。最多同时检查三个站点。首次使用时，其他六站需要在拾签内登录。未登录、需验证或超时的站点会留在「签到结果」里，其余站点继续处理。可以单点一个站，或选「依次处理登录与验证」。关掉清单后可以从首页「查看结果」重新进入。
3. 在站点原页完成登录或验证，返回签到页后拾签会继续。若站点跳到其他页面，点「回签到页」。「跳过」进入下一站，「停止」结束本轮处理。提交后才出现验证时，拾签会提示核对结果，当天再次批量运行会跳过尚待确认的提交。
4. 打开「每日首开签到」后，从次日开始，每天第一次打开或切回应用时检查已登录的站点和已启用自动重登的 AgentRouter。跨日按北京时间计算。应用关闭时不会启动后台任务。

## 七站规则

| 站点 | 入口与动作 | 进度记录 |
| --- | --- | --- |
| 星驰公益 | 从[仪表盘](https://xingchiapi.com/dashboard)调用站点客户端的每日签到接口 | 核对当天领取状态，兼容原签到卡片 |
| casa（大肥鱼） | 从[兑换页](https://apikey.casa/redeem)查询今日奖励，符合条件时提交签到 | 核对当天签到状态，奖励未开放就停止 |
| OmniAI | 调用[每日签到](https://sub.omniai.cc/custom/daily-checkin)日历面板的状态和签到接口 | 核对领取金额或当天已签状态 |
| OpenMinds | 从[每日领取](https://openminds.one/custom/claim)面板查询每日额度，只领当天的可补余额 | 「余额已满」可在使用额度后再试，保留邀请奖励 |
| ChatflowsAI | 从[每日签到](https://ai.chatflowsai.com/custom/daily-checkin)读取内嵌面板状态，符合条件时提交 | 按北京时间中午 12 点分轮，已签或重复提示时核对本轮状态 |
| freegg | [仪表盘](https://freegg.app/dashboard/)加载后检查登录后的用量标题 | 标为「已访问」，补贴到账需在站内确认 |
| AgentRouter | 可选[邮箱或用户名登录](https://agentrouter.org/login)，支持一键签到、每日首开及点「自动重登」单独运行 | 登录响应明确确认签到时显示「自动重登 · 已签到」。仅登录成功则显示「已重登 · 奖励待确认」 |

首页数字统计今天已处理的站点。点「签到记录」可以查看每次状态变化。站点菜单支持编辑、移除和手动记录，手动记录可当日撤销。一个站点域名对应一个网页登录会话。同一部手机上的系统浏览器与本应用分别维护登录状态。

## 自动重登与本机数据

自动重登只对内置的 AgentRouter 登录页开放，默认关闭。仅在你自己控制的手机上开启。该功能使用 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 的密钥和 AES-GCM 加密保存一个账号的登录资料。开启后，使用这台已解锁手机的人可以在拾签里触发登录，无需每次确认。密码不会进入首页、网页脚本或签到历史。

每次登录前先检查站点是否要求验证。两个地址合计每天最多提交一次自动登录，关闭、更换账号或更换域名都保留当天的尝试限制。站点拒绝登录时暂停，直到你更新设置。验证码、二次验证和第三方登录需要本人处理。自动重登独立于站点浏览窗口，不会替换浏览窗口当前登录的账号。

点已开启的 AgentRouter 站点下方「自动重登设置」→「关闭并删除」可移除已保存的资料。移除该站或切换域名也会删除本机重登资料。其他六站由站点自己维护登录状态，过期后在结果清单中处理。

## 参考应用和本版实现

参考用的 base.apk 是「镜站」3.9.31（未包含在仓库中）。静态检查发现主界面位于 assets/design-final.html。第 11311 行的 checkinAll 会按站点建组，最多同时跑六组，同站账号依次处理。第 10808 行的 autoCheckin 会按站点选择签到接口、网页操作或重登流程。需要本人处理的原因随各站结果返回。前台定时器每 20 秒检查一次，页面隐藏后暂停。

拾签独立实现了首页、站点窗口和任务队列。前五站先在应用内载入站点网页，使用站点自己的客户端查询并提交，仍依赖可用的登录状态和站点前端。首页不会读取站点的 Cookie 或令牌。站点改版导致提交前找不到兼容接口时，会尝试识别网页按钮。指定自定义按钮文字后使用网页模式。

接口提交前先在本机记录待确认状态，收到明确回复后更新。提交后超时只核对状态，当天不会自动改走网页再次领取。登录、验证和限流会暂停对应站点。首页保存站点配置及最近 500 条状态变化。站点接口或网页发生变化时，需按实际结果核对适配情况。

- [主界面和应用桥接](app/src/main/java/cn/shijian/shiqian/MainActivity.java)
- [网页窗口与点击流程](app/src/main/java/cn/shijian/shiqian/SitePanel.java)
- [五站接口签到](app/src/main/assets/direct.js)
- [站点余额查询](app/src/main/assets/balance.js)
- [AgentRouter 登录与回执判定](app/src/main/java/cn/shijian/shiqian/AgentLogin.java)
- [本机加密设置](app/src/main/java/cn/shijian/shiqian/AgentAccount.java)
- [签到识别规则](app/src/main/assets/checkin.js)
- [站点列表、批量管理和历史](app/src/main/assets/dashboard.js)

## 构建与验证

Windows 下使用 JDK 21、Android SDK Platform 36 和 Build Tools 36.0.0。项目内已备好编译工具。在项目目录执行以下 PowerShell 命令。

~~~powershell
.\build.ps1
node --test tests/checkin.spec.cjs tests/dashboard.spec.cjs tests/direct.spec.cjs tests/balance.spec.cjs
~~~

测试依赖 Node.js、Playwright 和 Chrome。升级时请保留本机 .local/signing 文件夹，后续版本需要用相同签名覆盖安装。仅将 dist 中的 APK 传到手机。

在 Android 14 隔离模拟器中，将 1.3.0 的 AgentRouter 地址改为 `https://ps.air-outer.com` 后，复现了额度列表和重登设置缺失。直接覆盖安装 1.3.1 后，原地址保留，额度列表恢复为七站，首页显示「自动重登设置」和「查本站额度」。此前也验证过从 1.2.0 升级到 1.3.0 时手动添加的 ChatflowsAI 保留原名且没有重复添加。

1.3.2 通过 57 组浏览器离线测试，新增 freegg 状态标签、零余额、小数、加载中和读数冲突等场景。1.3.1 通过 38 项 Android 离线检查，覆盖两种 AgentRouter 地址、登录资料按地址隔离、每日尝试次数、模拟签到和余额读取等。未用真实账号登录或领取，实际发放、网页余额和手机兼容性仍待确认。

开发时可执行下列命令生成独立测试包，在全新的 Android 14 模拟器上验证。此包的签名、包名与正式安装包分开，每轮生成新的测试签名。

~~~powershell
.\tests\android\Build-Offline.ps1
# 将构建输出目录下的 dist/Shiqian-1.3.2.apk 安装到临时模拟器后执行
adb -e shell am instrument -w cn.shijian.shiqian.offline/cn.shijian.shiqian.OfflineChecks
~~~
