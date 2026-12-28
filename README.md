# mifare-uid-cloner

把 Android 手机钱包里的虚拟 MIFARE Classic 门禁卡 **UID** 提取出来，并**批量写入** 2 代魔术卡（CUID/FUID）的工具与踩坑记录。

> ⚠️ **仅用于你本人拥有的设备、卡片与已获授权的场景。** 门禁卡 UID 是 bearer credential；仓库中所有 UID、AID、设备标识均为示例/占位值，请勿提交真实卡片数据。

## 用途（Purpose）

本仓库解决一个很具体的问题：**自己手机钱包里已经存好的门禁卡没有实体卡/读卡器时，如何把它复刻到自己的备用 CUID 魔术卡上，并支持批量制作。**

典型使用场景：

- **个人备用卡 / 家人用卡**：手机钱包（eSE）里已有一张能正常刷的门禁或电梯卡，想在备用 CUID 卡上复制一张，用于同一部电梯/同一扇门（本人或家人使用）；
- **批量制作**：需要做多张自己的备用卡时，用 `batch-cloner` 连续贴卡自动写入 UID，不必逐张手动操作；
- **技术研究 / 教学**：想了解 Android 钱包 Provider 权限、临时 root 的 uid 0 能力、`app_process` 环境依赖、MIFARE Classic block 0 结构与 CUID 魔术卡写入方式的工程师或安全研究者，可参考 `docs/writeup.md` 的完整复现流程与踩坑记录。

**明确不包含：**

- 不破解门禁系统、不推导密钥、不生成新的门禁凭证——只有你本来就拥有且能正常使用的卡 UID 才能被复刻；
- 只对“仅校验 UID”的读头有效；如果读头还校验扇区数据，本仓库不涉及（也不提供 eSE 数据提取）；
- 不绕过任何线上/云端鉴权；
- 仓库中的全部 UID、AID、设备标识均为占位符，使用者需自行填入自己有权处理的卡片数据。

**使用前提**：手机与卡片均为本人所有，或属于已获得明确授权的测试环境。

> English: extract the UID of a MIFARE Classic access card stored in *your own* Android wallet (temporary root → query a permission-protected ContentProvider as uid 0 → read `card.uid`), then batch-clone that UID onto gen2 magic (CUID/FUID) cards for personal backup/duplicate use. For owned devices/cards or authorized testing only; UID-only readers only.

## 适用品牌 / 系统（Keywords）

- **钱包 UID 提取路线（`vtool` + Provider）实测适用**：**vivo / iQOO** 手机上的 **vivo 钱包**（OriginOS 17，钱包 5.4.8.0；测试机 vivo X Fold5）。其他 OriginOS / 钱包版本可以按 `docs/writeup.md` 用 `dumpsys activity providers` 重找 Provider URI。
- **批量写卡路线（`batch-cloner`）品牌无关**：只要拿到 4 字节 UID、手上有 4 字节 UID 的 MIFARE Classic 1K 2 代魔术卡（CUID/FUID），任何带 NFC 的 Android 手机（vivo / iQOO / 小米 / Redmi / OPPO / 一加 / 荣耀 / 三星 / 原生 Android 等）都能用；不依赖 root，也不依赖钱包 App。
- **不直接适用**：小米钱包、华为钱包、OPPO/一加钱包、荣耀卡包等——它们的虚拟门禁卡实现和 Provider 权限模型不同，`vtool` 的钱包 Provider URI 需要重找；但拿到 UID 之后的写卡部分仍然通用。

> 关键词：vivo、iQOO、OriginOS、vivo 钱包、门钥匙、eSE、MIFARE Classic、CUID、FUID、魔术卡、UID 克隆、批量写卡、NFC、Android、门禁卡、电梯卡

## 这套东西做了什么

```
vivo 钱包（eSE 虚拟门禁卡）
  └─ NfcCardProvider.queryCards（受签名权限保护）
       └─ 临时 root 的 uid 0 绕过权限 → 读出 card.uid
            └─ 写入 CUID 魔术卡 block 0（UID + BCC + SAK/ATQA + 厂商字节）
                 └─ 电梯读头（只校验 UID 的情况下直接可用）
```

## 目录

| 路径 | 作用 |
|---|---|
| `AGENTS.md` | **给 AI Agent 的一页操作说明（把仓库交给 Agent 时先读它）**；`CLAUDE.md` 与 `.github/copilot-instructions.md` 指向此文件 |
| `skills/mifare-uid-clone/SKILL.md` | 可安装的 Agent Skill：把本次成功流程固化为按需触发的操作手册（写卡/批量写卡 + vivo 钱包读 UID + 排错） |
| `batch-cloner/` | 纯 Android framework 的批量写卡 App：前台循环贴卡，自动写 block 0，重贴自动验证，计数并写日志 |
| `vtool/` | `app_process` 小工具：以 uid 0 身份查 ContentProvider 并打印 Cursor（解决 root shell 无 App 身份的问题） |
| `tools/export_root_env.sh` | 从 adb shell 导出 `app_process` 所需环境（`BOOTCLASSPATH` 等）供 root shell 导入 |
| `tools/patch_content_cli.py` | 给 AOSP `content` CLI 打补丁，把 Java 输出重定向到文件 |
| `docs/writeup.md` | 完整研究记录：临时 root 管道注入、DAC/能力限制、app_process 环境、Provider 读取、block 0 写入与全部坑 |

## Batch Cloner 快速开始

适用于 **4 字节 UID 的 MIFARE Classic 1K** 卡；写入目标是 **2 代魔术卡（CUID/FUID，block 0 可写，Key A = `FFFFFFFFFFFF`）**。

```bash
cd batch-cloner
ANDROID_JAR=/path/to/sdk/platforms/android-36/android.jar \
BUILD_TOOLS=/path/to/sdk/build-tools/36.0.0 \
R8_JAR=/path/to/r8.jar \
./build.sh

adb install -r build/batchclone.apk
adb shell am start -n dev.uidclone.batch/.BatchCloneActivity
```

手机上：

1. 填 **目标 UID**（8 位十六进制，例如示例 `11223344`）和 **块 0 其余部分**（22 位十六进制；1K 卡通常是 `080400` + 8 字节厂商数据，例：`0804006263646566676869`）。
2. 点“应用目标并开始批量”。
3. 把空白 CUID 卡贴到 NFC 天线区约 1 秒拿开：
   - 新卡：自动写 block 0，震动，计数 +1；
   - 同一张卡再贴一次：自动识别 UID 已是目标，显示“已验证”；
   - 失败（认证失败/非 MIFARE Classic/非魔术卡）会显示原因，计数不加。
4. 连续换卡贴即可批量。日志保存在应用外部目录 `Android/data/dev.uidclone.batch/files/batch_clone.log`。

### 写入的 block 0 格式（4 字节 UID）

```
[ UID(4B) ][ BCC(1B) ][ SAK(1B) ][ ATQA(2B) ][ manufacturer(8B) ]
BCC = uid[0] ^ uid[1] ^ uid[2] ^ uid[3]
1K / 4-byte UID：SAK = 08，ATQA = 04 00
```

写卡走标准 `MifareClassic.authenticateSectorWithKeyA(0, FFFFFFFFFFFF)` + `writeBlock(0, block0)`。
普通 MIFARE Classic 卡 block 0 只读，只有魔术卡能改写。

## VTool 快速开始（钱包 UID 提取阶段用）

```bash
cd vtool
ANDROID_JAR=/path/to/android-36/android.jar R8_JAR=/path/to/r8.jar ./build.sh
adb push build/vtool.jar /data/local/tmp/vtool.jar
```

在临时 root 的 root shell 里（见 `docs/writeup.md`）：

```sh
# adb shell 端先创建世界可写输出文件（root 无 CAP_DAC_OVERRIDE，无法在 /data/local/tmp 新建）
adb shell 'rm -f /data/local/tmp/rootout; touch /data/local/tmp/rootout; chmod 666 /data/local/tmp/rootout'

# root shell 中执行
. /data/local/tmp/rootenv.sh
CLASSPATH=/data/local/tmp/vtool.jar app_process /system/bin vt.VTool rawq 'content://<authority>/<path>'

adb shell cat /data/local/tmp/rootout
```

`vtool` 通过反射调用 `IActivityManager.getContentProviderExternal()` + `IContentProvider.query(AttributionSource, ...)`，在 uid 0 下可读取受权限保护的 Provider（Android 对 uid 0 有权限特例）。具体 URI 因钱包版本而异，详见 writeup。

## 已知限制

- 只验证过 **UID 校验型**门禁/电梯读头；若读头还校验扇区数据，需要进一步从 eSE 提取扇区数据（本仓库不包含）。
- 临时 root 依赖具体机型和内核漏洞（见 writeup），**一次开机只能用一次，重启失效**。
- 本工具不会、也不能生成新的合法门禁凭证；它只复制你已拥有且能正常使用的卡。

## License

MIT（见 `LICENSE`）。文档与第三方工具（Chillet's Laboratory、MIFARE Classic Tool、AOSP）各自遵循其原始许可。
