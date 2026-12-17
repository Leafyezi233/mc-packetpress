# PacketPress

Minecraft **1.7.10 / Forge 10.13.4.1614** 的可选联机压缩模组。只要一端没装，就继续用原来的封包；两端都支持才自动压缩。它不提供联机隧道，不改登录、认证或加密，不要求额外端口。

**0.1.0-alpha.1 是实验版。** 已做离线协议验证，尚未在完整客户端和专用服之间登录、进世界或跑 GTNH。请先在独立测试实例试用。不要把它当作解决其他模组缺失或整合包版本不匹配的方法。

## 安装和判断是否生效

1. 在原本可以互相连接的两个 1.7.10 Forge 实例上，把同一个 `packetpress-1.7.10-0.1.0-alpha.1.jar` 放进各自的 `mods/`，重启。用普通的多人联机入口进入。
2. 两边日志分别出现 `PacketPress Z1 active (CLIENT)` 和 `PacketPress Z1 active (SERVER)` 才表示双向协商完成。只有 `available` 只表示本机已加载。
3. 断开时看 `sent` / `received`：压缩包数 / 总包数、原始包体字节 → 实际包体字节、节省百分比。统计从本端开始协商起，不含外层长度、TCP 等开销，不记录包内容或地址。
4. 单端安装、版本不匹配、缺少可用的 Zstd 本地库或标准管线边界不兼容时不启用压缩。两端不需要同步卸载；移除本模组并重启即可。不要与其他修改相同封包边界的模组叠加。

## 从源代码构建

推荐 Python 3.9+ 和完整 JDK 8（`java`、`javac`、`unpack200` 在 PATH 中）。在项目目录运行：

```sh
python3 build.py --forge-check --bench
```

Windows 可把 `python3` 换成 `py -3`。如果编译器是 JDK 17/21，执行上述命令前把 `JAVA8_HOME` 指向含 `unpack200` 的 JDK/JRE 8 根目录。Java 8 是这里实测的测试运行环境，不代表所有 GTNH 启动器都使用此版本。

首次运行会下载构建和测试用依赖到 `.cache/`，按 `build.py` 的固定 SHA-256 核对。之后加 `--offline` 可脱网重跑。构建通过后才会写入 `build/packetpress-1.7.10-0.1.0-alpha.1.jar`，成品不包含游戏、Forge 或测试类。只想快速跑基本检查可省略两个参数。无需 Gradle 或启动游戏服务器。

- `--forge-check`：从官方 Forge 补丁和原版服务端生成临时的 NetworkManager，并取官方客户端中的 C17、S3F 两个包类补齐专用服缺少的客户端构造器及读取接口；在 Java 8 的 LaunchWrapper 和 FML 事件转换器下运行模组入口及收发测试。临时游戏类不进入成品。
- `--bench`：测固定的合成包样本。一次 Linux x86-64、Java 8 测试中，1,000 个包体共 1,099,758 → 723,689 字节（省 34.2%）；13 轮中位数，直接透传约 0.08 毫秒，压缩并解压约 4.2 毫秒 / 千包。800 个小包、40 个已有 zlib 压缩的包和 40 个随机包没有缩小，收益来自 120 个含重复字段的样本。**不是 GTNH 实测，也不是网络延迟。**

## 为什么可以单端安装

- `acceptableRemoteVersions="*"` 使 Forge 不强制对方安装。模组只通过 FML 原有的 REGISTER 列表声明 `PktPress|Z1`。未收到对方同名通道声明时，不挂载封包处理器，也不向对方发额外的探测包。**本模组仍会出现在 Forge 原有的模组、通道列表中**，不是整条连接逐字节相同。比对的是普通游戏包和登录成功包。
- 收到对端声明、FML 连接建立，且原版通道处于 PLAY 时才安装处理器，通过原有自定义通道发送 4 字节 READY（`PP`、版本 1、C/S）。只有本端 READY 发送成功并收到对方正确的 READY 后，才启用本方向编码。解码从发 READY 时开始待命，避免网络包已到但对方 READY 事件还在等待游戏线程处理。每条连接只存一份状态，不跨连接复用字典；登录阶段的信号不会沿用。UNREGISTER 在当前连接上永久停止协商。
- 发送方向：原版包编码 → PacketPress → 原版 VarInt21 长度 → 原版加密（如有）。接收方向反过来。包体 256 至 2,097,151 字节才尝试 Zstandard 级别 1。加上标识仍不省字节就原样发送。压缩包体为 `FF FF FF FF 0F`（非法原版包 ID −1）加一个带长度和校验和的 Zstd 帧。解码检查单帧、长度上限和校验；损坏帧关闭该连接，不把损坏内容转交游戏。
- 不是全流量压缩。登录、握手、短包和很多已经压缩过的数据不会有收益，压缩也会消耗 CPU。

## 测试边界与实机复核

Forge 1.7.10 正常顺序：[服务端](https://github.com/MinecraftForge/FML/blob/1.7.10/src/main/java/cpw/mods/fml/common/network/handshake/FMLHandshakeServerState.java#L17-L26) 和[客户端](https://github.com/MinecraftForge/FML/blob/1.7.10/src/main/java/cpw/mods/fml/common/network/handshake/FMLHandshakeClientState.java#L29-L46) 均先切换到 PLAY 再发 REGISTER，握手完成后由 [NetworkDispatcher](https://github.com/MinecraftForge/FML/blob/1.7.10/src/main/java/cpw/mods/fml/common/network/handshake/NetworkDispatcher.java#L141-L190) 发布已连接事件。为避免跨线程投递顺序差异，测试在两端各跑 REGISTER、已连接、READY 的六种排列。

`--forge-check` 通过真实的 FML 可选模组判定、初始化、事件总线、NetworkDispatcher 及其 REGISTER/UNREGISTER 处理器，配合 Netty EmbeddedChannel 与 1.7.10 原版封包、分帧、AES/CFB8 编解码器。它对照 LOGIN → PLAY、仅客户端安装、仅服务端安装、不同协议版本、双端安装、重复注册、注销、分片和合包。测试跳过世界/玩家创建，手动触发连接事件、游戏线程的最终消息投递，并使用本地测试密钥；**不是在线认证或进服实测**。

实机验收建议在同一世界依次跑无模组对照、仅客户端、仅服务端、双端。每轮都先验证正常进服、区块加载、容器操作和重连。前三轮不应出现 `active`，双端要在两边确认激活。再用相同路线和操作对照收发统计与 CPU 开销。GTNH、其他网络优化模组、代理链路和不同平台的 JNI 加载需要分别验证。

## 上游材料

- Forge/FML 1.7.10：[连接握手和包转换](https://github.com/MinecraftForge/FML/blob/1.7.10/src/main/java/cpw/mods/fml/common/network/handshake/NetworkDispatcher.java)、[网络事件](https://github.com/MinecraftForge/FML/blob/1.7.10/src/main/java/cpw/mods/fml/common/network/FMLNetworkEvent.java)、[远端版本判断](https://github.com/MinecraftForge/FML/blob/1.7.10/src/main/java/cpw/mods/fml/common/network/internal/NetworkModHolder.java)。
- 成品内置 [zstd-jni 1.5.7-6](https://github.com/luben/zstd-jni/tree/v1.5.7-6) 及 [Zstandard 1.5.7](https://github.com/facebook/zstd/tree/v1.5.7) 的本地库。第三方许可文本在 `META-INF/packetpress/`。

### Experimental fixed LAN port (Minecraft 1.7.10)

In Minecraft's **Open to LAN** screen the host can toggle **LAN Port: Auto**
to a fixed port (default preset 25565) before clicking the original Start
button. The selection starts in Auto each time. To change the fixed preset,
add `-Dpacketpress.lan.port=25566` to the host's Java arguments and restart.
Values 1024–65535 are supported. An invalid preset hides the optional button.
If the requested port is occupied, vanilla reports publication failure; there
is no retry on a different port. Nothing is opened at startup. Neither
authentication, the dedicated server, router settings nor compression
negotiation are changed by this setting; guests do not need PacketPress to join.
The option may be hidden if another mod rewrites the same game hook or the
window is too small. This build adds port selection and an optional LAN discovery name.

Verification: run `JAVA8_HOME=/path/to/java8 python3 build.py --forge-check`
(use `--offline` only with pinned official dependencies already cached).
The test checks the exact official IntegratedServer bytecode delta and runs
the injected fixed-port branch. It does not launch a graphical Minecraft
client or claim real LAN join/occupied-port testing. The unchanged Forge
packet/framing suite verifies single-sided fallback and two-sided compression.

When the exact vanilla screen keyboard hook is available, click the port button
to enter Fixed, then type a custom port directly (first digit replaces the
preset; Backspace deletes one digit). Invalid fixed selections prevent Start
until corrected or switched back to Auto. Escape retains vanilla behavior.
If another mod already overrides the LAN screen keyboard method, the fixed
preset toggle still works without attaching the keyboard hook.

The **Room** control optionally changes the advertised name in the local LAN
discovery list for this session. Click it and type a plain name; Backspace edits
it and an empty name uses the original. It does not change a server-list ping
or the world's name. The control only appears where the vanilla LAN discovery
and keyboard hooks matched, and when there is space. It can briefly be hidden
at very small GUI scale resolutions. No access or authentication rules changed.
