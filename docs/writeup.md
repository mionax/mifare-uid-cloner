# 从 Android 钱包 eSE 里取出门禁卡 UID 并批量写到 CUID 魔术卡

> 基于 2026-12 对一台 vivo X Fold5（OriginOS 17、Android 16、内核 6.1.172、SM8650）的实操整理。
> 所有真实 UID、AID、设备序列号已替换为占位符。仅限本人设备/卡片与授权场景。

## 用途与范围

- **用途**：把本人手机钱包里已存的 MIFARE Classic 门禁卡 UID 读出来，复刻到本人/家人使用的备用 CUID 魔术卡并批量制作；同时作为 Android 钱包 Provider 权限、临时 root、MIFARE block 0 的技术研究记录。
- **前提**：设备与卡片为本人所有，或已获明确授权；只能复刻原本就能正常使用的卡 UID。
- **不做**：不破解门禁系统、不推导密钥、不生成未授权凭证、不处理需要扇区数据校验的场景、不绕过云端鉴权。

## 0. 结论

- 钱包的“门钥匙”虚拟 MIFARE 卡数据在 eSE 中；普通 adb、备份、分享、Provider（shell 调用）都拿不到。
- 用公开的临时 root（Chillet's Laboratory）拿到一个 **uid=0 的 root shell**，但它 **没有任何 capability**，不能直接读 `/data/data/com.vivo.wallet`，也没有 `su`。
- 这条 root shell 可以直接往 `app_process` 里注入 Java 代码；**uid=0 调用 ContentProvider 会自动通过 Android 权限检查**，由此从钱包 Provider 拿到卡片的明文 UID。
- 把 UID 按 MIFARE Classic block 0 格式（UID+BCC+SAK/ATQA+厂商字节）写到空白 CUID 魔术卡，电梯（只校验 UID 的读头）即可正常刷卡。
- 批量克隆用仓库里的 `batch-cloner` App：贴一张写一张，重贴自动验证。

```
[钱包 NfcCardProvider] --(uid 0 直接 IContentProvider.query)--> card.uid = A1B2C3D4
        |
        v  block0 = A1B2C3D4 + BCC(A1^B2^C3^D4=5E) + 080400 + 6263646566676869
[CUID 魔术卡 block 0] --> 电梯读头 --> 通过
```

---

## 1. 为什么常规路线都不行

| 路线 | 结果 |
|---|---|
| `dumpsys nfc` | 只看到默认路由指向 eSE、vivo.touch AID 路由，没有卡 UID |
| 钱包 UI | 只有卡名、使用场景、去刷卡/删卡/分享；没有卡号或 UID |
| 钱包 Provider（adb shell uid 2000 调） | 全部 `SecurityException: requires wallet.nfc.permission.*` |
| 钱包 App 私有数据 `/data/data/com.vivo.wallet` | 0700，属主 u0_aXXX，shell 无权；临时 root 也没有 capability |
| 官方备份/换机/分享 | 门禁卡不进入备份；分享只支持另一台带 NFC 的同账号 vivo 手机 |
| eSE / SE AccessKit | 没有可用的公开导出工具 |

所以必须走 **uid 0 调受保护 Provider** 或者注入钱包进程。

---

## 2. 临时 root 与“无能力 root”的现实

使用 Chillet's Laboratory（CVE-2026-98260 timer 链；上游：`https://github.com/MVN123123123123123/chillets-laboratory`）拿到 root shell：

- 该漏洞 **每次开机只能成功一次**，重启后 root 消失；失败可能卡死约 20 秒后自动重启。
- 成功后的进程树大致是：`Chillet app (Shizuku user service, uid 2000)` → `timer ... shell` → `sh -i`（uid 0，SELinux online shell 域）。
- **关键限制**：root shell 的 `Uid=0`，但 `CapEff=0`、`CapBnd=0x8000c0`（只有 SETUID/SETGID/SYS_NICE 的边界位）。没有 `CAP_DAC_OVERRIDE`/`CAP_DAC_READ_SEARCH`/`CAP_SYS_PTRACE`/`CAP_SYSLOG`/`CAP_SYS_MODULE`。
  - 因此读不了 `/data/data/<别的 uid>/...`（目录 0700）。
  - 也写不了 `/data/local/tmp` 里**新建**文件（该目录 `shell:shell 0771`，other 只有 x 没有 w）。
  - KernelSU late-load 也失败：`ksud` 读 `/proc/kallsyms` 被 `kptr_restrict=2` 拒绝（且没有 `CAP_SYSLOG` / `CAP_SYS_MODULE`）。

### 2.1 往 root shell 的管道里塞命令

Chillet 的 user service 启动 root shell 时给它接了一根 stdin 管道。user service 进程以 **uid 2000（shell）** 运行，所以 adb shell（同为 uid 2000）能打开它持有的 fd：

- 找到 `com.kpgc.timerroot:timer`（uid 2000）的 fd，其中 `fdN -> pipe:[...]` 就是 root shell 的 stdin 写端；
- `echo 'cmd' > /proc/<pid>/fd/<N>` 即可让 root sh 执行命令；
- root shell 的 stdout 被 App 的读取线程泵到 `/data/local/tmp/timer-shell.log`（adb 可读）。

**输出落盘技巧**：因为 root 没有 `CAP_DAC_OVERRIDE`，不能自己新建文件，但可以往**已存在且 other 可写**的文件追加。做法：

```sh
# adb shell（uid 2000）先建一个 666 文件
adb shell 'rm -f /data/local/tmp/rootout; touch /data/local/tmp/rootout; chmod 666 /data/local/tmp/rootout'
# root shell 里:
echo hi >> /data/local/tmp/rootout
```

---

## 3. 让 root shell 跑 `app_process`（最大的坑）

目标：从 uid 0 跑一段自写 Java（`vtool`），调用系统服务 / ContentProvider。

直接跑 `content query ...` 或 `app_process ...` 时现象很怪：

- 进程确实启动了（logcat 能看到 `app_process` / HWUI 初始化），但 **Java 层完全没有输出、也不写文件，退出码 0**；
- 连 `content --help` 都没输出。

原因：App 进程里的 root shell 继承的环境极其精简：

```
ANDROID_DATA=/data
ANDROID_ROOT=/system
HOME=/
PATH=/system/bin:/system/xbin:/sbin:/vendor/bin
TMPDIR=/data/local/tmp
```

缺少 ART 需要的 `BOOTCLASSPATH`（以及 `ANDROID_ART_ROOT`/`ANDROID_I18N_ROOT`/`ANDROID_TZDATA_ROOT` 等）。
**解决方案**：从 adb shell 导出这些环境变量到 `rootenv.sh`，root shell 里 `. /data/local/tmp/rootenv.sh` 再跑 `app_process`：

```sh
# 仓库 tools/export_root_env.sh 做的事
adb shell 'env' | grep -E '^(BOOTCLASSPATH|DEX2OATBOOTCLASSPATH|ANDROID_ART_ROOT|ANDROID_ASSETS|ANDROID_ROOT|ANDROID_DATA|ANDROID_I18N_ROOT|ANDROID_STORAGE|ANDROID_TZDATA_ROOT|ASEC_MOUNTPOINT|EXTERNAL_STORAGE|HOME|PATH|TMPDIR)=' | sed 's/^/export /' > rootenv.sh
adb push rootenv.sh /data/local/tmp/rootenv.sh
```

之后：

```sh
. /data/local/tmp/rootenv.sh
CLASSPATH=/data/local/tmp/vtool.jar app_process /system/bin vt.VTool rawq 'content://...'
```

`app_process` 正常工作了。

> 备注：也可以把 AOSP `content` CLI 的 `main()` 打补丁把 `System.out` 重定向到文件（`tools/patch_content_cli.py`）；但实测读钱包 `queryCards` 时 `content query` 打出来的行全为 NULL，而自写 `vtool` 直接调用 `IContentProvider.query` 拿到了正常字符串（具体原因未完全定位，选稳定路径）。

---

## 4. 用 uid 0 调 ContentProvider 读出卡片 UID

### 4.1 原理

- Android 的 `ActivityManager.checkComponentPermission()` 对 **uid == 0** 直接返回 GRANTED，因此 Provider 的 `readPermission` 限制在 root 身份下失效。
- `content` CLI 用的入口：`ActivityManager.getService().getContentProviderExternal(authority, userId, token, "*cmd*")`，然后 `IContentProvider.query(AttributionSource, uri, projection, queryArgs, cancellationSignal)`。
- `vtool` 用反射照抄这条路径（`README` 有用法），输出写 `/data/local/tmp/rootout`。

### 4.2 钱包 Provider 实际返回（vivo 钱包 5.4.8.0）

不同版本路径可能变化，下面是对该版本观察到的表面：

- `content://com.vivo.wallet.nfc.card.bag/queryCardBag`：返回卡片列表（卡名、类型、卡 AID 等），例如门禁卡 type=101，卡名、卡面；不含物理 UID。
- `content://com.vivo.pay.nfc/queryCards`：返回列
  `card.aid, card.type, card.uid, card.fenceInfo, card.verify, card.longActivate, card.mifareCarKey, card.carKeyUid, card.carKeyOemName, card.mifarePlace`
  - `card.uid` 就是钱包解密后的物理卡 UID（十六进制字符串，如 `A1B2C3D4`）。
  - `card.fenceInfo` 还带了卡片绑定时的经纬度围栏。
  - `MifareCardInfo.getCardId()` 内部用本地密钥解密数据库 `uid` 列；Provider 已帮我们解密，无需碰私有数据库。
- 其他 URI：`queryBusCards`、`activeCard`、`queryCardNumber`、`queryCardNum` 等。

钱包数据库是 `nfcesert16.db`，`mifare_card` 表里 `uid` 是密文、`sectorDataUuid` 引用云端扇区数据；这些数据在 `/data/data/com.vivo.wallet`（0700），临时 root 的 0 能力身份读不到，也不需要读。

> 说明：如果 `queryCards` 返回的行全为 NULL，先确认用的是直接 `IContentProvider.query`（vtool），并确认钱包进程已加载卡列表（`queryCardBag` 能列出卡）。本次调试中 `content` CLI 曾稳定复现全 NULL，换 vtool 后正常。

---

## 5. 把 UID 写进 CUID 魔术卡

### 5.1 block 0 格式（MIFARE Classic 1K，4 字节 UID）

```
byte 0-3 : UID (4 bytes, 大端显示，如 A1 B2 C3 D4)
byte 4   : BCC = UID[0]^UID[1]^UID[2]^UID[3]
byte 5   : SAK = 08 (1K)
byte 6-7 : ATQA = 04 00
byte 8-15: manufacturer bytes（8 字节）
```

示例（占位 UID `11223344`，SAK/ATQA 080400，厂商字节 `6263646566676869`）：

```
11223344  ^ BCC = 0x11^0x22^0x33^0x44 = 0x44
block0 = 11223344440804006263646566676869
```

### 5.2 写卡条件

- 目标卡必须是 **2 代魔术卡（CUID/FUID）**：`MifareClassic` 用 Key A `FFFFFFFFFFFF` 认证 sector 0 后，`writeBlock(0, data)` 才能改写 block 0。
- 普通 MIFARE Classic 的 block 0 是出厂只读的。
- 空白 CUID 卡默认密钥通常就是 `FFFFFFFFFFFF`、访问位 `FF078069`、数据全 0。

### 5.3 工具

- **MIFARE Classic Tool (MCT)**：`工具 → 克隆UID`。注意它的验证逻辑对大小写敏感：输入框里是小写 `a1b2c3d4` 时，写完后验证会误报 `UID不匹配 (a1b2c3d4 <-> A1B2C3D4)`，实际已写成功；输入大写就正常显示克隆成功。
- **batch-cloner（本仓库）**：批量场景直接用它，NFC reader-mode 前台循环，每贴一张自动写 block 0；重贴（UID 已等于目标）只显示“已验证”不重复计数。日志 `Android/data/dev.uidclone.batch/files/batch_clone.log`。
  - 常见小问题：贴太快/没贴正会出现一次 `Key A 认证失败`，拿开重贴即可。

---

## 6. 踩坑清单

| 现象 | 原因 | 处理 |
|---|---|---|
| 往 `/proc/<pid>/fd/<n>` 写命令成功但没执行 | 找错 fd / 进程已换 | 枚举 app 的 fd，确认 `-> pipe:[...]` 且对端是 timer 的 fd0；确认状态是“等待 root shell” |
| root shell 在 `/data/local/tmp` 建不了文件 | root 无 `CAP_DAC_OVERRIDE`，目录是 shell 0771 | 先用 adb shell 建好 666 文件，root 只追加 |
| `ls /data/data/<pkg>` 被拒 | 目录 0700 属主为 app uid | 改走 Provider / binder |
| `app_process` 启动后无输出、静默退出 | root shell 环境缺 `BOOTCLASSPATH` 等 | 先 `. rootenv.sh` |
| `content query` 查询返回行全 NULL | 未完全定位；与 `content` CLI 的调用/参数有关 | 用 `vtool` 直接 `IContentProvider.query` |
| `ksud late-load` 报 `Cannot parse kallsyms: Operation not permitted` | `kptr_restrict=2` 且无 `CAP_SYSLOG` | 不需要 KernelSU；uid 0 直接调 Provider 即可 |
| MCT 克隆后验证报 UID 不匹配 | 输入小写 vs 扫描大写，字符串 `equals` 区分大小写 | 输入大写，或忽略该报错直接看扫描到的 UID |
| 写第一下报 Key A 认证失败 | 卡片没贴正 / 离开太快 | 重贴一次 |
| 批量贴了很多张但日志只有几张 | App 被切到后台，reader mode 被关闭 | 保持 App 在前台（屏幕已设置常亮） |

---

## 7. 适用范围与未覆盖项

- 本方法在 **只校验 UID** 的电梯/门禁读头上验证通过；原钱包模拟卡在 eSE 中还有扇区数据，如果遇到还校验扇区内容的读头，需要另外从 eSE/钱包提取扇区数据（本次未做，本篇不涉及）。
- 临时 root 的可用性取决于机型/内核/漏洞，且**每次开机一次、重启失效**；批量写卡阶段不再需要 root（batch-cloner 只用普通 NFC 权限）。
- 不同钱包版本 Provider 的 authority/路径/列名可能不同，思路（uid 0 + getContentProviderExternal + 直接 query）是通用的。

## 8. 参考

- Chillet's Laboratory：`https://github.com/MVN123123123123123/chillets-laboratory`
- MIFARE Classic Tool：`https://github.com/ikarus23/MifareClassicTool`
- NXP MIFARE Classic 数据手册（block 0 / BCC / SAK / ATQA 定义）
- AOSP：`frameworks/base/cmds/content`、`ActivityManager.checkComponentPermission`、`ContentProvider.Transport` 对各代 `IContentProvider.query` 的适配
