# Yes Steve Model Unofficial — 1.12.2

An unofficial Minecraft 1.12.2 port of Yes Steve Model, with **YSGP v3 (new encryption format) support**
and **model-embedded `animation_controllers` support**.

[中文](#中文) · [English](#english)

---
---

<a id="中文"></a>

## 中文

Yes Steve Model 的非官方 1.12.2 移植。本分支在其基础上做了三件事：

1. **新增对 YSGP v3（新版加密格式）模型文件的读取支持**；
2. **支持模型内置的动画状态机（`animation_controllers`）** —— 让移动动画用**自定义名**（常见为中文）的模型
   也能正常播放走路 / 跑步 / 待机；
3. **修复了导致游戏 preInit 阶段崩溃的 Jackson classpath 问题**。

> 上游项目：[sddsd2332/YesSteveModel-Unofficial](https://github.com/sddsd2332/YesSteveModel-Unofficial)
> 本仓库为私有自用/备份分支。

### 一、模型格式支持情况

`.ysm` 文件有三种容器版本。本分支之前的版本只能读 v1 / v2。

| 格式 | 文件头特征 | 状态 |
|---|---|---|
| YSGP v1 | 偏移 0 直接是 `YSGP` 魔数 + 版本 1（AES + Deflate） | 原本支持 |
| YSGP v2 | 偏移 0 直接是 `YSGP` 魔数 + 版本 2（MD5 派生密钥的 AES） | 原本支持 |
| **YSGP v3（新版）** | **UTF-8 BOM + `YSGP` 文本头，`<crypto> 3`** | **本分支新增** |

v3 内部有多种二进制布局，由文本头里的 `<format>` 决定：

| `<format>` | 布局 | 状态 |
|---|---|---|
| `< 4` | legacyV1 | ✅ 已实现 |
| `4 – 15` | legacyV15 | ✅ 已实现 |
| `> 15` | modern | ✅ 已实现 |

三种布局均已实现，并且都用真实模型文件验证过。

除了 `.ysm` 单文件，`config/ysmu/custom/` 下也可以直接放**目录形式**的模型，有两种布局：

| 布局 | 特征 | 状态 |
|---|---|---|
| 1.1.4 | 顶层直接是 `main.json` / `arm.json` / `*.png` / `*.animation.json` | 原本支持 |
| **1.2.0（`spec 2`）** | 顶层只有 `ysm.json`，内容在 `models/`、`animations/`、`textures/` 子目录 | **本分支新增（直接读盘）** |

两种布局都是**直接读盘**：1.2.0 的元数据（名称、作者、缩放、额外动画名）写在 `ysm.json` 里，加载时**在内存中**并入几何的 `description`，**不做任何磁盘转换，不搬动、不删除任何文件**。

> 模型界面的「修复」按钮只对**加载失败**的目录生效。两种布局现在都能正常加载，所以它不会再碰这类模型——而它一旦动手就会摊平目录，并丢掉 `avatar/`、`sounds/`、`tac`/`carryon` 动画和原 `ysm.json`。

### 二、v3 格式与解密链路（维护参考）

v3 文件的整体结构：

```
[0 .. headerLen)        UTF-8 文本头，以 BOM + "YSGP" 开头（含 <format>/<crypto> 等标签）
[headerLen]             0x00 终止符
[headerLen+1 .. +5)     crypto 版本，小端 uint32，必须为 3
[.. size-64)            加密载荷
[size-64 .. size-32)    key（32 字节）
[size-32 .. size-8)     iv（24 字节）
[size-8  .. size)       文件校验值，小端 uint64
```

解密链路（每一步都必须与写入端严格同步）：

1. **完整性校验**：`CityHash64WithSeed(文件[0 .. size-8], SEED_FILE_VERIFICATION)` 必须等于尾部存的校验值；
2. **魔改 ChaCha20 解密**：注意它是**分块**的，每块的**大小**和**轮数**都由上一块解密结果的 CityHash 重新决定（轮数取 10/20/30）；
3. **MT19937-64 异或**：种子为 `CityHash64WithSeed(key‖iv, SEED_KEY_DERIVATION)`；
4. **去掉前缀**：前 2 字节是随机数长度（与 `0x3FF` 掩码），真实载荷在其后；
5. **魔改 Zstd 解压**：YSM 交换了块类型编码、把块长度异或了 `0xD4E9`，并魔改了校验位，需要先「洗白」成标准 Zstandard 帧再解压；
6. **解析二进制场景图**，还原出 `main.json` / `arm.json` / `*.animation.json` / `*.png`。

其中 `CityHash` 是**作者魔改过的版本**（换了三个质数 `k0/k1/k2`，并重写了 `Hash128to64`），
**不能**用任何现成的 CityHash 实现替代。

> 以上实现参考了作者提供的 YSMParser 工具（`YSMParser/external/` 与 `YSMParser/parsers/v3/`）。

### 三、模型内置动画状态机（`animation_controllers`）支持

新版 `.ysm` 模型会把移动动画放在**自定义名字**下（常见为中文），并用 Bedrock 风格的
`animation_controllers` 状态机来驱动，例如：

```json
{
  "移动": { "animations": ["行走动画"], "transitions": [ { "静止": "!ctrl.walk" } ] },
  "静止": { "animations": ["海边"] }
}
```

（`静止` 由 `initial_state` 指定；`ctrl.walk` 是移植版会提供的控制器变量。）

而 1.12.2 移植版只认 `AnimationRegister` 里**硬编码的 19 个英文标准名**
（`walk` / `run` / `idle` / `death` / `attacked` / …），
这类模型的标准槽位**是空的**，于是它播放的是空壳动画 —— 表现为**走路、跑步完全没有动作**。
（状态机数据其实一直被解析出来，只是**没有任何消费者**。）

**修复方式**：在解析期（`YsmV3Parser`）把状态机翻译成「标准名 → 实际动画名」，
并把实际动画的内容**复制到空的标准槽位**：

- `initial_state` 指向的状态，其首个动画映射到 `idle`；
- 某条 transition 的条件里**肯定**出现 `ctrl.X` 时，把**目标状态**的首个动画映射到 `X`；
- **否定**形式（`!ctrl.walk`）不算数 —— 它的意思是「不走路的时侯切回静止」，
  目标状态绑的并不是 walk 该播的动画；
- `ctrl.sneak` 不会误命中 `ctrl.sneaking`（匹配位置的右边不能再接标识符字符），
  括号包裹的否定（`!(ctrl.sneak)`）也能识别；
- **已有内容的槽位一律不覆盖**；没有状态机的模型原样返回 —— 既有模型完全不受影响。

> 只改了 `YsmV3Parser`：它不依赖任何 Minecraft 类型，因此无需为客户端模型类补 stub，
> 就能重编并做 MCP → SRG 重映射。

### 四、Jackson classpath 问题（已修复）

`geckolib3/geo/raw/pojo/` 下的 17 个 POJO 原本基于 **Jackson**（`ObjectMapper`、`@JsonProperty`、
`JsonDeserializer` 等）。但 **Forge 1.12.2 的运行环境只自带 Gson，不含 jackson-databind**，
导致游戏在 preInit 阶段直接崩溃：

```
NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper
```

修复方式：把这 17 个 POJO 迁移到 **Gson**（1.12.2 自带，零新增依赖），并移除
`jackson-databind` 的 embed 依赖。迁移时保持了全部公开 API（getter/setter/字段/枚举常量）不变。
原始的 Jackson 版本 POJO 保存在 `_jackson-bak/`（未纳入版本控制，仅本地参考）。

### 五、环境要求

- **Minecraft 1.12.2**
- **Forge 14.23.5.2847**
- **Java 8**

> ⚠️ 本 jar 使用 `--release 8` 编译，字节码为 Java 8（class major 52）。
> 这是必须的：游戏运行在 Java 8 上，而 Forge 自带的 ASM 无法处理更高版本的字节码
> （会报 `IllegalArgumentException` / `NoClassDefFoundError`）。

### 六、安装

1. 从 [Releases](../../releases) 下载最新的 `Yes-Steve-Model-Unofficial-1.0.3.jar`
   （或使用仓库内 `dist/` 下的同一文件 —— jar 内部的 `mod_version` 仍是 `1.0.1`）；
2. 放入 `.minecraft/mods/`；
3. 启动游戏。模型文件放在实例的 `config/ysmu/custom/` 目录下。

**服务端与免客户端**：把同一个 jar 放进服务端的 `mods/` 之后，**没装这个模组的客户端也能进服**。
服务端在握手阶段不再要求对端装有本模组（`@NetworkCheckHandler`）；而本模组的网络包对没有注册该通道
的客户端会被 Forge **放行给原版**，由原版静默忽略，所以不会掉线——这类玩家只是看到原版外观。
装了模组但版本较旧的客户端同样不受影响：协议没有新增消息，也没有改变任何发包条件。

### 七、构建说明（重要）

**本仓库无法直接用原样的 Gradle 配置构建**，原因与代码无关，而是上游工具链变了：

- `build.gradle` 里 pin 的 **RetroFuturaGradle `1.3.35` 已从 GTNH 仓库及各处镜像下架**；
- 仓库现存的 `2.0.3` / `2.0.4` 均以 **Java 25 编译（class major 69）**，Gradle 8.7 无法处理，
  需要 Gradle 9 + RFG 2.x 的 API 迁移。

因此 `dist/` 里的成品 jar 采用**定向重编**产出，脚本已随仓库提供：

```powershell
./tools/build/build.ps1 -JdkHome 'C:\jdk-17' -LibsDir 'C:\Users\me\.minecraft\libraries'
```

> 若系统禁用了脚本执行（Windows 默认如此），改用
> `powershell -NoProfile -ExecutionPolicy Bypass -File tools/build/build.ps1 -JdkHome ... -LibsDir ...`。

`-JdkHome` / `-LibsDir` 可省略（脚本会自行探测，或读取 `JAVA17_HOME` / `MINECRAFT_LIBRARIES`）。
`-LibsDir` 需包含 1.12.2 实际使用的这些库：guava 21.0、commons-lang3 3.5、jsr305 3.0.2、
fastutil 7.1.0、gson 2.8.0、commons-io 2.5、log4j-api 2.8.1 —— **不联网下载**。

**为什么必须做 SRG 重映射**：成品 jar 里的 Minecraft 引用是**已重映射**的 SRG 名
（`Minecraft.func_71410_x()`、`Minecraft.func_147113_T()`），而源码写的是 MCP 名
（`getMinecraft()`、`isGamePaused()`）。重编出来的类若直接写回 jar，编译期毫无异常，
运行时却会 `NoSuchMethodError`。脚本因此在编译后用 `RemapTool check` 找出仍是 MCP 形态的引用、
按 `srg-map.txt` 改写，并在**仍有残留时让构建直接失败**。

重编 `YesSteveModel`（`@Mod` 类）这类会引用 Forge 类型的类时，编译还需要**只用于编译**的 Forge 桩
（`tools/build/stubs/net/minecraftforge/**`）。打包步骤会把它们从 jar 里剔除，并在有残留时让构建
直接失败——桩一旦进包会遮蔽 Forge 的真类（例如桩里的 `NetworkRegistry.newSimpleChannel()` 返回
`null`，而 `PacketHandler` 正是用它初始化通道，进包就等于一加载就崩）。

详细说明、各部分作用与已知限制见 `tools/build/README.md`。

依赖：

```
io.airlift:aircompressor:0.27       // Maven 依赖：纯 Java Zstandard 解码器，Apache-2.0
net.burningtnt.webp (SimpleWEBP)    // 源码内置：纯 Java WebP(VP8L) 解码器，Apache-2.0
                                    //   说明与许可证见 third-party/
```

### 八、本次改动清单

- **目录模型的 1.2.0（`spec 2`）布局原生支持**（`FolderFormat`）：以 `ysm.json` 为准识别布局，从
  `models/` / `animations/` / `textures/` 读取，并把清单元数据（名称、作者、缩放、
  `extra_animation_names`）**在内存中**并入几何的 `description`；此前只认 1.1.4 扁平布局，
  这类模型连模型列表都进不去。附带把贴图表改为**保序**，并把 `files.player.texture[0].uv`
  指定的贴图排到第一位 —— `ServerModelInfo.getTexture()` 取的就是第一个元素，原先顺序由
  HashMap 决定，同时带 `skin.png` 与 `texture.png` 的模型会大面积用错贴图
  （1.0.1 修过 `YsmFormat` / `EncryptTools`，漏了 `FolderFormat`）
- **嵌套目录导致的启动崩溃修复**（`FolderFormat`）：不再用目录名重拼路径，改用目录自身的真实路径，
  id 取相对 `custom/` 的相对路径。旧写法在 `custom/` 下再嵌一层目录时会抛
  `IllegalArgumentException: Parameter 'directory' is not a directory`，服务端 `preInit` 直接崩
- 新增 `LocalModelLoader`：服务端同步会清空客户端注册表，之后把 `config/ysmu/custom/` 下的本地模型
  补注册回去（服务端已下发的同名模型以服务端为准），模型列表里不会再消失
- `YesSteveModel` 增加 `@NetworkCheckHandler`：替换 Forge 的默认网络检查器，**没装本模组的客户端
  也能进服**；协议不新增消息、不改发包条件，旧版本客户端不受影响
- 构建：`RemapTool` 改为只重写类中实际存在的映射；新增只用于编译的 Forge 桩；打包时剔除
  `net/minecraftforge/**` 桩，并在有残留时让构建失败
- **模型内置动画状态机的解析期归一化**（`YsmV3Parser`）：新增 `STANDARD_ANIMATIONS` 常量，以及
  `normaliseAnimationAliases()` / `collectControllerAliases()` / `firstAnimationOf()` /
  `mentionsControllerFlag()` / `isNegated()` / `applyAnimationAliases()` / `animationHasBones()` /
  `isIdentifierChar()` 共 8 个私有方法，并在 `parse()` 末尾调用一次。它从模型自带的
  `animation_controllers` 读出「标准状态 → 实际动画名」，再把实际动画的内容**复制**到**空**的
  标准槽位（已有内容的槽位一律不覆盖）。以 `亚托莉.ysm` 为例，`walk` / `run` / `idle` 的骨骼数
  由 **0 / 0 / 0** 变为 **55 / 49 / 65**
- 新增 `com.fox.ysmu.ysm` 包：
  `YsmCityHash64`、`YsmXChaCha20`、`YsmMt19937_64`、`YsmZstd`、`YsmZstdCodec`、
  `YsmV3Crypto`、`YsmByteReader`、`YsmV3Parser`
- v3 的**三种二进制布局全部实现**：legacyV1（`<format> < 4`）、legacyV15（`4–15`）、modern（`> 15`），
  含动画控制器、声音、函数、语言、载具/投掷物子模型、GUI 背景与头像等区块
- `YesModelUtils.input()` 增加 v3 识别与分发（v1/v2 行为不变）
- **贴图处理修正**（这三处都会表现为「白模」）：
  - 只输出 1.12.2 渲染器真正使用的贴图，不再输出头像、法线/高光图、GUI 背景与载具/投掷物贴图 ——
    它们原本会被当作「模型贴图」参与默认贴图的竞争；
  - 贴图名按 `ResourceLocation` 允许的字符集规范化：含大写、空格或中文时构造函数会抛异常，
    导致该模型**所有贴图都注册不上**；
  - **WebP(VP8L) 贴图转码为 PNG** —— 游戏运行的 Java 8 其 `ImageIO` 没有 WebP 解码器；
- `YsmFormat` / `EncryptTools` 的贴图表改为**保序**（`LinkedHashMap`），
  使「第一张贴图」即默认贴图由文件顺序决定，而不是 HashMap 的随机顺序
- **OptiFine 光影下头部姿态错乱的修复**：开启光影后，OptiFine 为生成阴影贴图会把实体**再渲染一遍**，
  同一帧里模型于是被绘制多次。而 geckolib 的 `AnimationProcessor.tickAnimation` 是按 `seekTime`
  判断要不要重新求解的（`seekTime = manager.tick + timer.renderPartialTicks`，同一帧内是定值）：
  **第二次绘制会整段跳过，骨骼根本不会被重新写回动画姿态**。
  身体和四肢因此毫发无伤（第二次什么都没写），但 `CustomPlayerModel` 把玩家视角叠加到头部时用的是
  **自增**（`head.rotationX += 视角`），于是头部被叠加了**双份**俯仰与转头，低头角度直接翻倍 ——
  表现为**头埋进胸口**。而关闭光影只绘制一次，所以症状随之消失。
  现在改为保存「尚未叠加视角的动画姿态」作为基准，每次绘制都用 `基准值 + 视角` 重新赋值：
  绘制多少次结果都一致，并且始终使用最新的视角数据。
  该修复**不依赖 OptiFine 检测**，对任何「一帧绘制多次」的情形同样成立；未开光影时行为**完全不变**。
- 17 个 geckolib POJO：Jackson → Gson
- `gradle/scripts/dependencies.gradle`：移除 jackson-databind，新增 aircompressor

### 九、验证情况

在 **153 个真实模型文件**（来自两个模型目录）上做了全量扫描：

| `<format>` | 布局 | 样本数 | 结果 |
|---|---|---|---|
| 1 | legacyV1 | 10 | ✅ 全部成功 |
| 4 / 9 / 15 | legacyV15 | 86 | ✅ 全部成功 |
| 26 / 28 / 31 | modern | 51 | ✅ 全部成功 |
| — | 旧版 v1/v2（非 v3） | 6 | ✅ 被正确拒绝，交由旧路径处理 |

具体验证手段：

- **全量解码**：147 个 v3 文件全部成功，每个都产出 `main.json` + `arm.json`，且产出的 JSON 全部可被解析；
- **WebP 解码器逐像素验证**：内置的 SimpleWEBP 用它自带的 **41 组 webp/png 测试图对**逐像素比对，
  **41/41 通过**（唯一差异是全透明像素的 RGB 值，alpha 完全一致，视觉上无意义）；
- **贴图正确性**：逐一确认受影响的模型其默认贴图已变为正确的基础贴图（此前会选中箭矢/马/头像贴图），
  所有输出贴图名均符合 `ResourceLocation` 规则，且解出的图像经像素统计确认为真实贴图而非空白；
- **元数据交叉校验（独立证据）**：文件头里有**明文**自述信息，解出的 `ysm.json` 里有**解密后二进制**中的同一信息，两者在 name / license / free 上完全一致（覆盖 format 4/15/26/28/31）；
- **走 mod 自身代码路径**：用 mod 的 `Converter.fromJsonString()` 解析产出的 `main.json`，各 format 样本（骨骼 100–1175 根）全部通过并完成序列化往返；
- **Java 8 实测**：在**游戏实际使用的 Java 8 运行时**（1.8.0_51）上，仅用「新 jar + gson 2.8.0」跑通以上全部验证；jar 内 502 个 class 均为 class major 52。
- **动画状态机修复的验证（在游戏实际使用的 gson 2.8.0 下）**：`亚托莉.ysm` 的 `walk` / `run` / `idle`
  由 **0 / 0 / 0** 变为 **55 / 49 / 65** 根骨骼，与源动画 `行走动画` / `跑步动画` / `海边` 一一对应；
  对照模型 `baalice60.ysm` 保持 **68 / 45 / 2** 不变。两个整合包下共 **19 个模型**的输出与改动前基线
  **逐项相同**（`withController=3`、`emptyWalkSlot=0`、`needsAlias=0`），即**零回归** —— 其中 3 个
  自带状态机但槽位已有内容的模型确实没有被覆盖。
- **实机验证**：把模型重命名为纯 ASCII（`yatuoli.ysm`）后放进整合包实测，**走路 / 跑步 / 待机动画正常播放**
  —— 修复前走动是完全没有动作的。
- **光影修复的行为验证**：把「同一帧绘制两次」的场景用反射直接喂给修复后的 `applyHeadLook`（阴影通道 +
  主通道，两次 `seekTime` 相同）：修复后头部俯仰为 **基准 + 40° = 68.65°**，即只叠加了一份；
  而未修复的自增写法在同一场景下得到 **基准 + 80° = 108.65°** —— 恰好翻倍，这正是「头埋进胸口」的来历。
  另外还覆盖了同帧内绘制 5 次、两名玩家交错绘制、同帧内视角数据更新、以及下一帧动画重新求解后基准刷新
  等情形，全部通过。
- **实机验证**：在整合包中**开启光影实测，头部姿态恢复正常**（此前头会埋进胸口）；关闭光影时行为与以往一致。
- **1.2.0 目录模型原生加载的验证（走 mod 自身代码路径，未实机）**：把 `oralkingwinefox` 复制一份到
  临时目录后，直接用 `FolderFormat.listModelIds()` / `getModelData()` 读取，得到
  `listModelIds = [oralkingwinefox]`、`model keys = [main, arm]`、`animation keys = [extra, main, arm]`、
  **`texture order = [skin.png, texture.png]`**（第一个即被选中的主贴图；`skin.png` 是 244×244 的
  真皮肤，读出的字节数 21385 与文件一致）、`has extra_info = true`、`ysm_height_scale = 0.7`、
  `ysm_width_scale = 0.7`、`extra_animation_names = […, "蹲", "注意时间并没有停止", "看股票", "死"]`
- **免客户端进服的验证状态**：已确认 `@NetworkCheckHandler` 是 RuntimeVisible 注解且挂在方法上、
  `checkRemote(Map, Side)` 的字节码为 `iconst_1; ireturn`（无条件放行），并且包内不再含此前实验中
  新增的 11 号消息（协议与 1.0.2 一致）。**尚未实机确认**没装模组的客户端能成功进服。

旧的 v1/v2 文件会抛出明确的「不是 v3 文件」异常，并由 `YesModelUtils` 的原有分支处理，行为不变。

### 十、许可与致谢

- 本仓库沿用上游的 MIT 许可（见 `LICENSE.md`）；
- Yes Steve Model 原作者及其模型作者；
- YSGP v3 解密方式的参考实现来自作者提供的 YSMParser 工具。

---
---

<a id="english"></a>

## English

An unofficial Minecraft 1.12.2 port of Yes Steve Model. This branch adds three things on top of it:

1. **Support for reading YSGP v3 (the new encryption format) model files**;
2. **Support for model-embedded `animation_controllers`** — models whose locomotion clips live under
   custom (often non-English) names now play walk / run / idle correctly;
3. **A fix for the Jackson classpath crash that killed the game during `preInit`.**

> Upstream project: [sddsd2332/YesSteveModel-Unofficial](https://github.com/sddsd2332/YesSteveModel-Unofficial)
> This repository is a private, personal/backup fork.

### 1. Model format support

A `.ysm` file can use one of three container versions. Before this branch, only v1 / v2 could be read.

| Format | Header signature | Status |
|---|---|---|
| YSGP v1 | `YSGP` magic at offset 0 + version 1 (AES + Deflate) | Supported originally |
| YSGP v2 | `YSGP` magic at offset 0 + version 2 (AES with an MD5-derived key) | Supported originally |
| **YSGP v3 (new)** | **UTF-8 BOM + `YSGP` text header, `<crypto> 3`** | **Added by this branch** |

Inside v3 there are several binary layouts, selected by `<format>` in the text header:

| `<format>` | Layout | Status |
|---|---|---|
| `< 4` | legacyV1 | ✅ Implemented |
| `4 – 15` | legacyV15 | ✅ Implemented |
| `> 15` | modern | ✅ Implemented |

All three layouts are implemented, and each was verified against real model files.

Besides a single `.ysm` file, `config/ysmu/custom/` also accepts **directory** models, in one of two layouts:

| Layout | Marker | Status |
|---|---|---|
| 1.1.4 | `main.json` / `arm.json` / `*.png` / `*.animation.json` at the top level | Supported originally |
| **1.2.0 (`spec 2`)** | only `ysm.json` at the top level; content under `models/`, `animations/`, `textures/` | **Added by this branch (read directly)** |

Either layout is read **straight from disk**: a 1.2.0 model keeps its metadata (name, authors, scales,
extra animation names) in `ysm.json`, and that is merged into the geometry `description` **in memory** —
no on-disk conversion, and no file is moved or deleted.

> The "repair" button in the model screen only applies to directories that failed to load. Both layouts
> now load, so it no longer touches such models — and when it does run it flattens the folder and drops
> `avatar/`, `sounds/`, the `tac`/`carryon` animations and the original `ysm.json`.

### 2. The v3 format and its decryption chain (maintainer notes)

Overall layout of a v3 file:

```
[0 .. headerLen)        UTF-8 text header, starting with BOM + "YSGP" (holds <format>/<crypto> ...)
[headerLen]             0x00 terminator
[headerLen+1 .. +5)     crypto version, little-endian uint32, must be 3
[.. size-64)            encrypted payload
[size-64 .. size-32)    key (32 bytes)
[size-32 .. size-8)     iv  (24 bytes)
[size-8  .. size)       file verification value, little-endian uint64
```

The decryption chain (every step must stay in lockstep with the writer):

1. **Integrity check**: `CityHash64WithSeed(file[0 .. size-8], SEED_FILE_VERIFICATION)` must equal the
   value stored in the tail;
2. **Modified ChaCha20**: note that it is **chunked**, and each chunk's **size** and **round count**
   are re-derived from a CityHash of the previously decrypted chunk (rounds become 10/20/30);
3. **MT19937-64 XOR**: seeded with `CityHash64WithSeed(key‖iv, SEED_KEY_DERIVATION)`;
4. **Strip the prefix**: the first 2 bytes are a nonce length (masked with `0x3FF`); the real payload follows;
5. **Modified Zstd**: YSM permutes the block-type encoding, XORs the block length with `0xD4E9` and
   alters the checksum, so the frame must first be "washed" back into a standard Zstandard frame
   before decompression;
6. **Parse the binary scene graph** into `main.json` / `arm.json` / `*.animation.json` / `*.png`.

The `CityHash` here is a **modified build** (three different primes `k0/k1/k2` and a rewritten
`Hash128to64`). Any stock CityHash implementation will produce different values and **cannot** be
substituted.

> The implementation was written against the YSMParser tool provided by the original author
> (`YSMParser/external/` and `YSMParser/parsers/v3/`).

### 3. Model-embedded animation controllers (`animation_controllers`)

New-format `.ysm` models put their locomotion clips under **custom names** (usually non-English) and
drive them from a Bedrock-style `animation_controllers` state machine, for example:

```json
{
  "移动": { "animations": ["行走动画"], "transitions": [ { "静止": "!ctrl.walk" } ] },
  "静止": { "animations": ["海边"] }
}
```

(`静止` is the state named by `initial_state`; `ctrl.walk` is a controller variable the port already
supplies.)

The 1.12.2 port, however, only triggers on the **19 hard-coded standard names** from
`AnimationRegister` (`walk` / `run` / `idle` / `death` / `attacked` / ...). Those models leave the standard slots **empty**, so the port plays the
empty shells and the model shows **no movement at all while walking or running**. (The state-machine
data was always parsed — it simply had **no consumer**.)

**The fix** translates the state machine into "standard name -> actual animation" aliases while parsing
(`YsmV3Parser`) and copies the real clip into the **empty** standard slot:

- the state named by `initial_state` contributes its first animation as `idle`;
- when a transition's condition **positively** mentions `ctrl.X`, the **target** state's first animation
  is used for `X`;
- **negated** conditions (`!ctrl.walk`) do not count — they mean "switch back to idle when not walking",
  and the target state does not carry what walk should play;
- `ctrl.sneak` does not match `ctrl.sneaking` (a match may not be followed by an identifier character),
  and a parenthesised negation such as `!(ctrl.sneak)` is still recognised;
- a slot that already carries bones is **never overwritten**, and a model without a controller returns
  its bytes untouched — existing models are completely unaffected.

> Only `YsmV3Parser` changed: it is free of Minecraft types, so it needed no client-model stubs and
> could be recompiled and MCP -> SRG remapped on its own.

### 4. The Jackson classpath problem (fixed)

The 17 POJOs under `geckolib3/geo/raw/pojo/` were originally built on **Jackson** (`ObjectMapper`,
`@JsonProperty`, `JsonDeserializer`, ...). Forge 1.12.2 ships Gson but **not** jackson-databind, so
the game crashed outright during `preInit`:

```
NoClassDefFoundError: com/fasterxml/jackson/databind/ObjectMapper
```

The fix migrates those 17 POJOs to **Gson** (bundled with 1.12.2, so no new dependency) and drops
the embedded `jackson-databind` dependency. The entire public API (getters/setters/fields/enum
constants) was kept intact. The pristine Jackson versions are kept in `_jackson-bak/`, which is not
tracked by git and exists only as a local reference.

### 5. Requirements

- **Minecraft 1.12.2**
- **Forge 14.23.5.2847**
- **Java 8**

> ⚠️ This jar is compiled with `--release 8`, i.e. Java 8 bytecode (class major 52).
> That is mandatory: the game runs on Java 8, and Forge's bundled ASM cannot handle newer bytecode
> (it fails with `IllegalArgumentException` / `NoClassDefFoundError`).

### 6. Installation

1. Download the latest `Yes-Steve-Model-Unofficial-1.0.3.jar` from [Releases](../../releases)
   (or use the identical file under `dist/` in this repository — the jar's internal `mod_version`
   is still `1.0.1`);
2. Drop it into `.minecraft/mods/`;
3. Launch the game. Model files go into the instance's `config/ysmu/custom/` directory.

**Server side / clients without the mod**: with the same jar in the server's `mods/`, a client that does
**not** have this mod can join. The server no longer requires the mod on the other side during the
handshake (`@NetworkCheckHandler`), and for a client that never registered the channel Forge hands the
mod's packets to vanilla, which ignores unknown channels silently — so those players simply see the
vanilla look. Clients running an older version of the mod are unaffected as well: the protocol gains no
new message and no send condition changed.

### 7. Build notes (important)

**This repository cannot be built with its Gradle configuration as committed.** The cause is
unrelated to the code — the upstream toolchain changed:

- The pinned **RetroFuturaGradle `1.3.35` has been removed** from the GTNH repository and every
  mirror checked;
- The `2.0.3` / `2.0.4` versions that remain are compiled for **Java 25 (class major 69)**, which
  Gradle 8.7 cannot process; they need Gradle 9 plus an RFG 2.x API migration.

The jar in `dist/` is therefore produced by a **targeted rebuild**, and the script ships with the
repository:

```powershell
./tools/build/build.ps1 -JdkHome 'C:\jdk-17' -LibsDir 'C:\Users\me\.minecraft\libraries'
```

> If script execution is disabled (the default on many Windows installs), use
> `powershell -NoProfile -ExecutionPolicy Bypass -File tools/build/build.ps1 ...`.

Both arguments are optional if `JAVA17_HOME` / `MINECRAFT_LIBRARIES` are set or the paths are where
the script expects them. `LibsDir` needs the 1.12.2 versions of guava 21.0, commons-lang3 3.5,
jsr305 3.0.2, fastutil 7.1.0, gson 2.8.0, commons-io 2.5 and log4j-api 2.8.1; nothing is downloaded.

**Why the SRG remapping step is essential**: the shipped jar refers to Minecraft methods by their
**SRG** names (`Minecraft.func_71410_x()`, `Minecraft.func_147113_T()`), while the sources use **MCP**
names (`getMinecraft()`, `isGamePaused()`). A recompiled class written into the jar as-is links
perfectly and then fails at runtime with `NoSuchMethodError`. The script therefore runs
`RemapTool check` after compiling, rewrites whatever is still MCP-shaped according to `srg-map.txt`,
and **fails the build if anything remains**.

Recompiling `YesSteveModel` (the `@Mod` class), or anything else referring to Forge types, also needs
**compile-only** Forge stubs (`tools/build/stubs/net/minecraftforge/**`). The packaging step strips them
from the jar and fails the build if any survives — a stub that reaches the jar shadows the real Forge
class (the stub `NetworkRegistry.newSimpleChannel()` returns `null`, and `PacketHandler` initialises its
channel from exactly that call, so shipping one would crash on load).

See `tools/build/README.md` for the details, what each file is for, and the known limits.

Dependencies:

```
io.airlift:aircompressor:0.27       // Maven dependency: pure-Java Zstandard decoder, Apache-2.0
net.burningtnt.webp (SimpleWEBP)    // vendored source: pure-Java WebP (VP8L) decoder, Apache-2.0
                                    //   see third-party/ for the notice and licences
```

### 8. Changes in this branch

- **Native support for the 1.2.0 (`spec 2`) folder layout** (`FolderFormat`): the layout is recognised
  by `ysm.json`, content is read from `models/` / `animations/` / `textures/`, and the manifest metadata
  (name, authors, scales, `extra_animation_names`) is merged into the geometry `description` **in
  memory**. Only the flat 1.1.4 layout used to be recognised, so such models never reached the model
  list. The texture map is now **order-preserving** and the texture named by
  `files.player.texture[0].uv` comes first — `ServerModelInfo.getTexture()` returns the first entry, and
  that order used to be HashMap order, so a model shipping both `skin.png` and `texture.png` rendered
  with the wrong image over most of its surface (1.0.1 fixed this for `YsmFormat` / `EncryptTools`, but
  missed `FolderFormat`)
- **Fix for the `preInit` crash caused by a nested directory** (`FolderFormat`): the scan reads every
  directory through its own path and derives the model id from its path relative to `custom/`. The old
  code rebuilt the path from the directory name, which threw
  `IllegalArgumentException: Parameter 'directory' is not a directory` for a directory one level deeper
- New `LocalModelLoader`: a server sync clears the client registries, and this re-registers the models
  under `config/ysmu/custom/` afterwards (an id the server has already sent wins), so they stay usable
  and visible in the model list
- `YesSteveModel` gained a `@NetworkCheckHandler`, replacing Forge's default network checker, so
  **clients that do not have the mod can join**; no new message and no changed send condition, so older
  clients are unaffected
- Build: `RemapTool` rewrites only the mappings a class actually contains; compile-only Forge stubs were
  added; packaging strips `net/minecraftforge/**` stubs and fails the build if any survives
- **Parse-time normalisation of model-embedded animation controllers** (`YsmV3Parser`): a new
  `STANDARD_ANIMATIONS` constant plus eight private methods — `normaliseAnimationAliases()`,
  `collectControllerAliases()`, `firstAnimationOf()`, `mentionsControllerFlag()`, `isNegated()`,
  `applyAnimationAliases()`, `animationHasBones()` and `isIdentifierChar()` — invoked once at the end
  of `parse()`. It reads "standard state -> actual animation" out of the model's own
  `animation_controllers` and **copies** the real clip into the **empty** standard slot (a slot that
  already carries bones is never overwritten). For `亚托莉.ysm` this takes `walk` / `run` / `idle` from
  **0 / 0 / 0** to **55 / 49 / 65** bones
- New `com.fox.ysmu.ysm` package:
  `YsmCityHash64`, `YsmXChaCha20`, `YsmMt19937_64`, `YsmZstd`, `YsmZstdCodec`,
  `YsmV3Crypto`, `YsmByteReader`, `YsmV3Parser`
- **All three v3 binary layouts implemented**: legacyV1 (`<format> < 4`), legacyV15 (`4–15`) and
  modern (`> 15`), including animation controllers, sounds, functions, languages,
  vehicle/projectile sub-models, GUI backgrounds and avatars
- `YesModelUtils.input()` now detects and dispatches v3 files (v1/v2 behaviour unchanged)
- **Texture handling fixes** (each of these showed up as an untextured "white model"):
  - only textures the 1.12.2 renderer actually uses are emitted; avatars, normal/specular maps, GUI
    backgrounds and vehicle/projectile textures are no longer emitted, because every `.png` reaching
    the output competes to become the model's default texture;
  - texture names are normalised to the character set `ResourceLocation` accepts — an uppercase
    letter, a space or a CJK character makes its constructor throw, which aborts texture
    registration for the whole model;
  - **WebP (VP8L) textures are transcoded to PNG**, because the Java 8 runtime the game uses has no
    WebP support in `ImageIO`.
- The texture maps in `YsmFormat` / `EncryptTools` are now **order-preserving** (`LinkedHashMap`), so
  the first texture of the package — the default — is chosen by file order instead of HashMap order.
- **Fix for the corrupted head pose with an OptiFine shader enabled**: with shaders on, OptiFine
  renders entities a second time to fill its shadow map, so the model is drawn more than once per
  frame. geckolib's `AnimationProcessor.tickAnimation` decides whether to re-solve from `seekTime`
  (`manager.tick + timer.renderPartialTicks`, constant within one frame), so the **second draw
  short-circuits and the bones are never written back to their animated pose**. Body and limbs are
  unaffected (nothing is written on that pass), but the head look rotation in `CustomPlayerModel`
  used to *add itself* to the current value (`head.rotationX += look`), so the head received the
  pitch and yaw **twice** and the downward angle doubled — the head ended up buried in the chest.
  Turning shaders off drew it once, which is why the symptom disappeared.
  It now keeps the un-modified animated pose as a base and re-assigns `base + look` on every draw,
  so any number of draws gives the same result and the latest look data is always used.
  The fix involves **no OptiFine detection** and covers any "drawn more than once per frame" case;
  behaviour with shaders off is completely unchanged.
- 17 geckolib POJOs: Jackson → Gson
- `gradle/scripts/dependencies.gradle`: removed jackson-databind, added aircompressor

### 9. Verification

A full sweep was run over **153 real model files** from two model directories:

| `<format>` | Layout | Files | Result |
|---|---|---|---|
| 1 | legacyV1 | 10 | ✅ all decoded |
| 4 / 9 / 15 | legacyV15 | 86 | ✅ all decoded |
| 26 / 28 / 31 | modern | 51 | ✅ all decoded |
| — | legacy v1/v2 (not v3) | 6 | ✅ correctly rejected, left to the legacy path |

What was checked:

- **Bulk decode**: all 147 v3 files succeeded, each producing `main.json` + `arm.json`, with every
  emitted JSON parsing cleanly;
- **WebP decoder, pixel-exact**: the bundled SimpleWEBP decoder was checked against its own
  **41 webp/png reference pairs** — **41/41 match**, the only differences being RGB values under
  fully transparent pixels (alpha itself matched exactly, so nothing visible differs);
- **Texture correctness**: for every affected model the texture the mod now selects as the default
  is the correct base texture (previously an arrow / horse / avatar image could win), every emitted
  texture name is a valid `ResourceLocation` path, and the decoded images were checked by pixel
  statistics to be real textures rather than blank;
- **Metadata cross-check (independent evidence)**: the v3 header carries the package metadata in
  **plain text**, while the decoded `ysm.json` carries the same metadata from the **encrypted
  binary body**; the two agree on name / license / free (covering formats 4/15/26/28/31);
- **Through the mod's own code path**: the produced `main.json` parses via the mod's
  `Converter.fromJsonString()` and survives a round-trip for every format sampled (100–1175 bones);
- **On Java 8**: all of the above ran on the **exact Java 8 runtime the game uses** (1.8.0_51) with
  nothing but the new jar + gson 2.8.0 on the classpath; all 502 classes in the jar are class
  major 52.
- **Animation-controller fix, verified under gson 2.8.0** (the version the game ships): `walk` / `run` /
  `idle` for `亚托莉.ysm` go from **0 / 0 / 0** to **55 / 49 / 65** bones, matching the source clips
  `行走动画` / `跑步动画` / `海边`, while the control model `baalice60.ysm` stays at **68 / 45 / 2**.
  Across both modpacks all **19 models** produce output identical to the pre-change baseline
  (`withController=3`, `emptyWalkSlot=0`, `needsAlias=0`) — no regression — and the three models that
  ship a controller but already had content in the standard slots were indeed left untouched.
- **On real hardware**: with the model renamed to a pure-ASCII file name (`yatuoli.ysm`) and dropped
  into the modpack, walking / running / idling all animate correctly in game — before the fix the
  model showed no movement at all.
- **Behavioural check of the shader fix**: the "one frame, drawn twice" situation was fed straight
  into the fixed `applyHeadLook` through reflection (shadow pass + main pass, both with the same
  `seekTime`). The fixed code ends up at **base + 40° = 68.65°**, i.e. exactly one look rotation,
  while the old additive form lands on **base + 80° = 108.65°** — precisely doubled, which is where
  "head buried in the chest" came from. Also covered: five draws in one frame, two players
  interleaved, look data updated within the same frame, and the base being refreshed after the
  animation is re-solved on the next frame. All passed.
- **On real hardware**: with an OptiFine shader enabled the head now holds its correct pose in game
  (it used to sink into the chest), and behaviour with shaders off is unchanged.
- **Native 1.2.0 folder loading, checked through the mod's own code path (not in game)**: a copy of
  `oralkingwinefox` was read directly with `FolderFormat.listModelIds()` / `getModelData()`, giving
  `listModelIds = [oralkingwinefox]`, `model keys = [main, arm]`, `animation keys = [extra, main, arm]`,
  **`texture order = [skin.png, texture.png]`** (the first entry is the one that gets selected;
  `skin.png` is the real 244×244 skin and its 21385 bytes match the file), `has extra_info = true`,
  `ysm_height_scale = 0.7`, `ysm_width_scale = 0.7` and
  `extra_animation_names = […, "蹲", "注意时间并没有停止", "看股票", "死"]`
- **Status of the no-client-mod change**: `@NetworkCheckHandler` is confirmed to be a RuntimeVisible
  annotation on the method, `checkRemote(Map, Side)` compiles to `iconst_1; ireturn` (unconditional
  acceptance), and the jar no longer carries message id 11 that an earlier experiment added — the
  protocol matches 1.0.2 byte for byte. **In-game confirmation that a client without the mod can join
  is still outstanding.**

Legacy v1/v2 files raise an explicit "not a v3 file" error and are handled by the pre-existing
`YesModelUtils` branch, unchanged.

### 10. License and credits

- This repository keeps the upstream MIT license (see `LICENSE.md`);
- The original Yes Steve Model authors and the model creators;
- The reference implementation for YSGP v3 decryption comes from the YSMParser tool provided by the
  original author.
