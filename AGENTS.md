# AGENTS.md — 给 AI Agent 的使用说明

> 任何人把这个仓库交给自己的 Agent 时，**先读这一页**。读完即可照做；细节原理见 `docs/writeup.md`。

## 0. 一句话

本仓库把 **用户自己的 Android 手机钱包里已存的 MIFARE Classic 门禁卡 UID** 读出来，并**写到用户自己的空白 CUID 魔术卡**（可批量）。
只允许用于 **用户本人拥有/获授权的设备与卡片**；文档中的 UID（如 `11223344`）全部是占位符。

> 若你的 Agent 支持 Skills：本仓库的 `skills/mifare-uid-clone/SKILL.md` 是同一套流程的可按需触发操作手册（包含触发词、决策树、可粘贴命令与校验判据）；本 `AGENTS.md` 是更短的总入口。

**适用品牌**：钱包 UID 提取流程实测为 **vivo / iQOO 的 vivo 钱包（OriginOS）**；`batch-cloner` 写卡流程只依赖 Android NFC + CUID 魔术卡，任何品牌 Android 手机通用（小米/Redmi/OPPO/一加/荣耀/三星等均可，只要能拿到目标 UID）。其他品牌钱包的 Provider URI 不同，不要照抄 vivo 的包名/URI，需用 `dumpsys activity providers` 另行定位。

## 1. 先判断用户要做哪一步

| 用户诉求 | 走哪条路 | 是否需要 root |
|---|---|---|
| 已经有目标 UID，想写一张/批量写 CUID 魔术卡 | `batch-cloner/`（Android App） | 不需要 |
| 不知道 UID，想从 Android 钱包（eSE 虚拟卡）里取出来 | `vtool/` + 临时 root（`docs/writeup.md` 第 2~4 节） | 需要（一次性，重启失效） |
| 电梯/门禁还校验扇区数据，UID 克隆后刷不开 | 超出本仓库范围，明确告知用户并停止 | — |

## 2. 必须先向用户确认的输入（不要编造/猜测）

1. **目标 UID**：4 字节（8 位十六进制，如 `11223344`）。可从钱包 Provider 读出，或用户自己提供。
2. **块 0 其余部分**（22 位十六进制，= SAK(1B)+ATQA(2B)+厂商数据(8B)）；1K/4 字节 UID 卡的稳妥默认值是：
   `0804006263646566676869`
3. **卡片类型**：必须是 **2 代魔术卡（CUID/FUID，block 0 可写）**，普通 MIFARE Classic 写不了 block 0。
4. **设备状态**（仅 vtool 路线）：Android 手机已连 adb、已通过 Chillet's Laboratory 等拿到临时 root shell；以及钱包版本/包名。不同钱包版本的 Provider URI 可能不同。

如果用户只是说“帮我克隆/再来一张”，而 UID 已经能从上一步/历史记录拿到，直接沿用，不要重复索要。

## 3. 路线 A：batch-cloner（最常用，无需 root）

### 构建

```bash
cd batch-cloner
ANDROID_JAR=/path/to/android-36/android.jar \
BUILD_TOOLS=/path/to/build-tools/36.0.0 \
R8_JAR=/path/to/r8.jar \
./build.sh
# 产物: build/batchclone.apk
```

- `android.jar` 来自 Android SDK platform；`BUILD_TOOLS` 需含 `aapt2`、`zipalign`、`lib/apksigner.jar`；
  `R8_JAR` 从 `https://dl.google.com/dl/android/maven2/com/android/tools/r8/<ver>/r8-<ver>.jar` 下载。
- 首次构建会生成 `batch-cloner/debug.keystore`（debug 签名）。

### 安装与启动

```bash
adb install -r batch-cloner/build/batchclone.apk
adb shell am start -n dev.uidclone.batch/.BatchCloneActivity
```

### 手机操作（或让用户操作）

1. 在 App 输入：**目标 UID**、**块 0 其余部分** → 点“应用目标并开始批量”。
2. 保持 App 在前台（屏幕常亮已开启）。
3. 把空白 CUID 卡贴到手机 NFC 天线区约 1 秒拿开：
   - 新卡：自动写 block 0，震动，计数 +1，日志 `写入成功 #n：原UID xxxx → 目标`；
   - 同一张卡再贴：显示“已验证”（UID 已是目标，不重复计数）；
   - 失败会显示原因（认证失败 / 非 MIFARE Classic / 回读不一致）。
4. 批量场景：换下一张继续贴，无需点按。

### 读取结果 / 核对

```bash
adb shell 'cat /sdcard/Android/data/dev.uidclone.batch/files/batch_clone.log'
```
日志每行：时间 + 原 UID → 目标 UID + 写入的 block 0。

### 写入规则（排错用）

```
block0(16B) = UID(4B) + BCC(1B) + SAK(1B) + ATQA(2B) + manufacturer(8B)
BCC = uid[0]^uid[1]^uid[2]^uid[3]
1K + 4-byte UID: SAK=08, ATQA=0400
写入方式: MifareClassic.authenticateSectorWithKeyA(0, FFFFFFFF FFFF) 后 writeBlock(0, block0)
```

## 4. 路线 B：从钱包提取 UID（vtool + 临时 root）

完整步骤与坑见 `docs/writeup.md` 第 2~4 节。核心流程：

1. 用 Chillet's Laboratory（见 writeup 链接）拿到 uid=0 的 root shell（一次性，重启失效；**没有 capability**，读不了 `/data/data/<pkg>`，也新建不了 `/data/local/tmp` 文件）。
2. `adb shell` 侧先建可写输出文件：
   ```bash
   adb shell 'rm -f /data/local/tmp/rootout; touch /data/local/tmp/rootout; chmod 666 /data/local/tmp/rootout'
   ```
3. 导出 `app_process` 环境（**关键**：root shell 默认没有 `BOOTCLASSPATH`，否则 `app_process` 会静默退出）：
   ```bash
   tools/export_root_env.sh > /tmp/rootenv.sh
   adb push /tmp/rootenv.sh /data/local/tmp/rootenv.sh
   ```
4. 构建并推送 vtool：
   ```bash
   cd vtool
   ANDROID_JAR=/path/to/android-36/android.jar R8_JAR=/path/to/r8.jar ./build.sh
   adb push build/vtool.jar /data/local/tmp/vtool.jar
   ```
5. 向 root shell 注入命令（Chillet 的 root sh stdin 是 user-service 进程的某个 pipe fd：`ls -l /proc/<user-service-pid>/fd | grep pipe`，`echo '...' > /proc/<pid>/fd/<N>`；输出在 `/data/local/tmp/timer-shell.log`）：
   ```sh
   . /data/local/tmp/rootenv.sh
   CLASSPATH=/data/local/tmp/vtool.jar app_process /system/bin vt.VTool rawq 'content://<authority>/<path>'
   ```
6. 读结果：`adb shell cat /data/local/tmp/rootout`。
7. 钱包 Provider 示例（vivo 钱包 5.4.8.0，其他版本自行在 `dumpsys activity providers` 里找）：
   - `content://com.vivo.wallet.nfc.card.bag/queryCardBag` → 卡片清单（卡名、类型 101=门禁卡、卡 AID）
   - `content://com.vivo.pay.nfc/queryCards` → 含 `card.uid`（明文物理 UID）等列
   - 如果 `content` CLI 查出来全 NULL，改用 `vtool` 直接 `IContentProvider.query`（本仓库就是因此写了 vtool）。

## 5. 校验清单（交付前自检）

- [ ] 日志中每个成功条目都有 `原UID <旧> → 目标 <新> 块0=...`；block 0 十六进制长度 = 32。
- [ ] 至少一次重贴成功条目，日志出现 `已验证：UID=<目标>`；或让用户拿卡去读头实测。
- [ ] 目标卡是 CUID/FUID 魔术卡，不是普通 MIFARE Classic。
- [ ] 仓库/回复中不出现任何未脱敏的真实 UID、设备序列号、门禁点名称；示例一律用 `11223344`。
- [ ] 如果用户电梯/门禁刷不开：先问是否 UID 校验型；本仓库不含扇区数据，需如实说明超出范围，不要伪造“已提取扇区数据”。

## 6. 常见错误速查

| 现象 | 处理 |
|---|---|
| `Key A 认证失败` | 没贴正/拿开太快；重贴一次即可（认证 key 是 `FFFFFFFFFFFF`） |
| `不是 MIFARE Classic 卡` | 卡片类型不对；本仓库只支持 MIFARE Classic |
| 写了没反应 / 日志没新增 | App 不在前台（reader mode 被关）；切回 App 保持前台 |
| 重贴显示“已验证”而不是“写入成功” | 正常：该卡 UID 已经是目标 |
| `app_process` 静默退出、没输出 | root shell 没导入 `rootenv.sh`（缺 `BOOTCLASSPATH`） |
| root 在 `/data/local/tmp` 建不了文件 | 0 能力 root 无 `CAP_DAC_OVERRIDE`；先由 adb shell 建 666 文件 |
| 读 `/data/data/<pkg>` 被拒 | 目录 0700；走 Provider/vtool，不要试图 chmod（无 cap） |
| KernelSU late-load `Cannot parse kallsyms` | `kptr_restrict=2` 且无 `CAP_SYSLOG`；本仓库不需要 KernelSU |
| MCT 克隆后报 UID 不匹配 | MCT 大小写比较 bug；输入大写或换 batch-cloner |

## 7. 禁止事项

- 不得用于非本人/未授权设备与卡片；不得在仓库、issue、日志中贴真实门禁 UID/序列号/地址。
- 不得虚构构建成功、写入成功或实测结果；不确定就标“未验证”。
- 不要修改 root/exploit 相关第三方工具的源码许可；引用请指向原始项目（见 README / writeup）。
