---
name: mifare-uid-clone
description: 从自有 Android 手机钱包（实测 vivo/iQOO vivo 钱包门钥匙）提取 MIFARE Classic 门禁卡/电梯卡 UID，并写入或批量写入 CUID/FUID 魔术卡（MIFARE Classic block 0），以及相关临时 root、app_process、ContentProvider 排查。Use when the user mentions 门禁卡克隆、电梯卡、门钥匙、MIFARE UID、CUID/FUID 魔术卡、批量克隆UID、vivo 钱包、iQOO、OriginOS、vivo-wallet, or cloning an access-card UID onto a magic card.
---

# MIFARE UID Clone（Android 钱包门禁卡 → CUID 魔术卡）

本 skill 是 `mifare-uid-cloner` 仓库的可执行操作手册：只做**用户本人拥有/获授权**的设备与卡片的 UID 复制。细节原理与全部踩坑见 [`../../docs/writeup.md`](../../docs/writeup.md)；仓库总规则见 [`../../AGENTS.md`](../../AGENTS.md)。

## 0. 适用范围（先确认）

- **能做的**：
  1. 已知目标 UID → 写入 / 批量写入 **2 代魔术卡（CUID/FUID，block 0 可写）**；
  2. 设备已 root（临时 root 即可）→ 从 **vivo / iQOO 的 vivo 钱包** Provider 读出门钥匙卡的 `card.uid`（实测 vivo 钱包 5.4.8.0 / OriginOS 17）；
  3. 写完后重贴验证 UID，电梯/门禁实测。
- **不做的**：破解门禁系统、推导密钥、生成未授权凭证、打磨扇区数据校验的读头（本仓库不含 eSE 扇区数据提取）、绕过云端鉴权。
- **需要用户提供/确认的输入**（能推断就不要多问）：
  - `<TARGET_UID>`：4 字节 UID，8 位十六进制，如 `11223344`（示例占位符，禁止把真实 UID 提交进仓库/公开日志）；
  - `<REST_HEX>`：block 0 其余 11 字节（22 hex）。1K + 4 字节 UID 默认用 `0804006263646566676869`（SAK=08 + ATQA=0400 + 厂商字节 `"bcdefghi"`）；
  - 卡片是否为 CUID/FUID 魔术卡（普通 MIFARE Classic 无法写 block 0）；
  - 设备是否已连 adb + 是否有可用的临时 root（仅“从钱包提取 UID”需要）。

## 1. 决策树

| 用户情况 | 走哪条 |
|---|---|
| 已有 UID（用户提供 / 历史记录 / 已从钱包读出），要写卡或批量写卡 | → **路线 A：batch-cloner**（无需 root） |
| 只知道手机钱包里有卡，要拿 UID | → **路线 B：vtool + 临时 root**（拿到 UID 后再回路线 A） |
| 已克隆 UID 但读头刷不开，怀疑还校验扇区数据 | 如实告知超出本仓库范围，停止，不要伪造“已提取扇区数据” |
| 非 vivo/iQOO 钱包（小米/华为/OPPO/荣耀…）想提 UID | 说明本仓库没有该钱包的 Provider URI 记录；可指导用 `dumpsys activity providers` 自行找，但不要编造 |

## 2. 路线 A：batch-cloner（写卡 / 批量写卡，不需要 root）

### 构建（在仓库根目录执行）

```bash
cd batch-cloner
ANDROID_JAR=/path/to/android-36/android.jar \
BUILD_TOOLS=/path/to/build-tools/36.0.0 \
R8_JAR=/path/to/r8.jar \
./build.sh
# 产出 batch-cloner/build/batchclone.apk
```

- `android.jar`：Android SDK platform；`BUILD_TOOLS` 需含 `aapt2`、`zipalign`、`lib/apksigner.jar`、`lib/d8.jar`（未设 `R8_JAR` 时用 d8.jar）；`R8_JAR` 可从 `https://dl.google.com/dl/android/maven2/com/android/tools/r8/<ver>/r8-<ver>.jar` 下载。
- 首次构建会生成 `batch-cloner/debug.keystore`（已 .gitignore）。
- **本机如果已经有打好的 APK**：`~/tools/batchclone-personal.apk`（用户个性化双目标版）或 `batch-cloner/build/batchclone.apk` 可直接安装，不必重新编译。

### 安装 / 启动

```bash
adb -s <SERIAL> install -r batch-cloner/build/batchclone.apk
adb -s <SERIAL> shell am start -n dev.uidclone.batch/.BatchCloneActivity
```

### 操作（让用户在手机上做，或 adb 驱动）

1. 填 **目标 UID**（8 hex）和 **块 0 其余部分**（默认 `0804006263646566676869`）→ 点“应用目标并开始批量”。
2. App 保持前台（已 `FLAG_KEEP_SCREEN_ON`）；连续把空白 CUID 魔术卡贴到手机背面 NFC 区约 1 秒拿开。
3. 每次成功：震动 + 黄色计数 +1 + 日志 `写入成功 #n：原UID <旧> → <目标> 块0=<32hex>`。
4. 同一张已写入的卡再贴：显示“已验证”（UID 已等于目标，不重复计数）。
5. 失败提示：`Key A 认证失败（请贴正/重试）` → 重贴；`不是 MIFARE Classic 卡` → 卡不对；`回读不一致` → 重试/换卡。

### 读取日志核对

```bash
adb -s <SERIAL> shell 'cat /sdcard/Android/data/dev.uidclone.batch/files/batch_clone.log'
```

**成功判据**（交付前必须看到）：日志里每个 `写入成功` 的 `块0=` 是 32 位 hex，且等于 `block0(目标 UID)`；每个已写卡至少一次 `已验证：UID=<目标>` 或用户实测通过。

## 3. 路线 B：从 vivo 钱包读 UID（vtool + 临时 root）

> 需要：adb 可用的 Android 手机（vivo/iQOO + vivo 钱包）、可用的临时 root（如 Chillet's Laboratory，见 `docs/writeup.md` 第 2 节；**一次开机一次，重启失效**）。
> 关键限制：root shell 是 `uid=0` 但 **CapEff=0**：读不了 `/data/data/<pkg>`，也不能在 `/data/local/tmp` 新建文件；但 uid 0 调 ContentProvider 会通过 Android 权限检查。

### B1. 准备可写输出文件（adb shell 侧，uid 2000 建好 666 文件）

```bash
adb -s <SERIAL> shell 'rm -f /data/local/tmp/rootout; touch /data/local/tmp/rootout; chmod 666 /data/local/tmp/rootout'
```

### B2. 准备 app_process 所需环境（**必做**，否则静默失败）

```bash
tools/export_root_env.sh > /tmp/rootenv.sh      # 或 ANDROID_SERIAL=<SERIAL> tools/export_root_env.sh > /tmp/rootenv.sh
adb -s <SERIAL> push /tmp/rootenv.sh /data/local/tmp/rootenv.sh
```

### B3. 构建并推送 vtool

```bash
cd vtool
ANDROID_JAR=/path/to/android-36/android.jar R8_JAR=/path/to/r8.jar ./build.sh
adb -s <SERIAL> push build/vtool.jar /data/local/tmp/vtool.jar
```

（已有 `~/tools/vtool.jar` 时可直接 push，无需本地编译。）

### B4. 把命令注入临时 root 的 root shell

- root shell 一般是 `com.kpgc.timerroot:timer`（user service，uid shell 2000）fork 出来的 `timer ... shell` → 子进程 `sh -i`（uid 0）。
- root shell 的 stdin 是 user-service 进程持有的某个 pipe 写端：

```bash
adb -s <SERIAL> shell 'ps -A -o PID,PPID,USER,NAME,ARGS | grep -E "timerroot|timer .*shell|sh -i"'
adb -s <SERIAL> shell 'ls -l /proc/<USER_SERVICE_PID>/fd | grep pipe'
```

- 找到 pipe 写端 `<FD>`（例：`/proc/19256/fd/82 -> pipe:[...]`），把命令写进去即可（同一个 uid 2000 才能打开）：

```bash
adb -s <SERIAL> shell "cat > /proc/<USER_SERVICE_PID>/fd/<FD> <<'EOF'
. /data/local/tmp/rootenv.sh
CLASSPATH=/data/local/tmp/vtool.jar app_process /system/bin vt.VTool rawq 'content://com.vivo.wallet.nfc.card.bag/queryCardBag'
CLASSPATH=/data/local/tmp/vtool.jar app_process /system/bin vt.VTool rawq 'content://com.vivo.pay.nfc/queryCards'
EOF"
sleep 2
adb -s <SERIAL> shell 'cat /data/local/tmp/rootout'
```

- 若写 pipe 后没反应：确认 FD 是写端、对端是 root shell 的 stdin；root shell 输出通常还会落到 `/data/local/tmp/timer-shell.log`（可看）。（`/data/local/tmp` 下这俩 jar/脚本都需要 `adb push`，由 uid 2000 完成。）

### B5. 解析返回（vivo 钱包 5.4.8.0 实测）

- `content://com.vivo.wallet.nfc.card.bag/queryCardBag` → 卡片清单：`cardType`（101=门禁卡）、`cardName`、`cardAid`（如 `A0000003964D...4000000`）。
- `content://com.vivo.pay.nfc/queryCards` → 每张卡一行，列包含 **`card.uid`**（明文物理 UID，8 hex）、`card.aid`、`card.type`、`card.fenceInfo` 等。
- 其他：`queryBusCards`、`activeCard`（`activeAid/activeType`）、`queryCardNumber` 等。
- **如果 `content query` 打印全 NULL**：不要纠缠，直接用 `vtool`（`IContentProvider.query`）路径；`vtool` 输出格式 `ROW | card.aid(t3)=... | card.uid(t3)=A1B2C3D4 | ...`。
- 钱包私有库 `nfcesert16.db` 的 `mifare_card.uid` 是密文，不需要读库；Provider 的 `getCardId()` 已解密。

### B6. 拿 UID 回路线 A

把上面读到的 `card.uid` 当作 `<TARGET_UID>`，回到路线 A 写卡。完成写卡后，后面不再需要 root。

## 4. block 0 规则（写卡排错核心）

```
block0 (16 bytes) = UID(4) + BCC(1) + SAK(1) + ATQA(2) + manufacturer(8)
BCC = uid[0] ^ uid[1] ^ uid[2] ^ uid[3]
1K + 4-byte UID: SAK=08, ATQA=04 00
例：UID=11223344 → BCC=44 → block0 = 11223344 44 080400 6263646566676869
写入：MifareClassic.authenticateSectorWithKeyA(0, FFFFFFFFFFFF) → writeBlock(0, block0)
```

- 普通 MIFARE Classic 卡 block 0 只读；只有 CUID/FUID 魔术卡能改。
- MIFARE Classic Tool (MCT) 的“克隆UID”工具可用，但它验证时对小写输入会误报 `UID不匹配 (a1b2c3d4 <-> A1B2C3D4)`（大小写比较 bug），不是写失败。

## 5. 常见错误速查

| 现象 | 原因 / 处理 |
|---|---|
| `Key A 认证失败` | 卡没贴正/拿开太快；重贴。密钥是 `FFFFFFFFFFFF` |
| `不是 MIFARE Classic 卡` | 卡类型不对；工具只支持 MIFARE Classic |
| 贴卡无任何日志 | App 不在前台（reader mode 关闭）；切回「批量克隆UID」 |
| 重贴显示“已验证”而非“写入成功” | 正常：该卡 UID 已等于目标 |
| root shell 里 `app_process` 无输出、静默退出 | 没 `. /data/local/tmp/rootenv.sh`（缺 `BOOTCLASSPATH`） |
| root 在 `/data/local/tmp` 无法新建文件 | `CapEff=0` 无 DAC override；先由 adb shell 建 666 文件 |
| `ls /data/data/<pkg>` 被拒 | 0700 目录 + 无 capability；不要 chmod，走 Provider/vtool |
| `ksud late-load` 报 `Cannot parse kallsyms` | `kptr_restrict=2` 且无 `CAP_SYSLOG`；不需要 KernelSU，忽略 |
| root 进程拿不到新权限 | 重启后 root 失效；重新用 Chillet's Laboratory 拿一次 |

## 6. 安全 / 交付规则

- 只复制用户**本人已能正常使用**的卡；示例 UID 永远用 `11223344` 等占位符。
- 不要在仓库、日志、回复里写真实门禁 UID、卡 AID、设备序列号、小区/门禁点名称（清理临时文件时同样注意）。
- 不伪造构建成功/写入成功/实测结果；不确定标“未验证”。
- 测量到“写成功”必须有日志证据（`写入成功` + `块0=` 32 hex，或 `已验证`），最好让用户实测读头。
