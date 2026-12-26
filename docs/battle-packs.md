# 幻形者大战对战包指南

对战包把棋子、技能、规则和自制美术放进一个 ZIP。**想让所有新局都使用同一套内容，服主把 ZIP 放进世界目录即可。** 只想和朋友试一盘，可以由服主开放房主选包，让房主在游戏内选择本房的内容。

服务器和所有玩家都要安装支持对战包的同一版模组及前置。下文的 `<世界>` 指含 `level.dat` 的存档目录，`<游戏目录>` 指当前启动的客户端实例目录。开启版本隔离时，直接用游戏内的「打开文件夹」最方便。

## 服主先用铜灯精灵试一局

1. 使用 `build/distributions/lantern-battle-pack.zip`。有源码时，在项目根目录运行 `.\gradlew.bat lanternPack` 就能生成这份[铜灯精灵示例](../examples/lantern)。打开压缩包应能直接看到 `data/` 和 `assets/`，外面不要再套一层 `lantern/`。
2. 把整个 ZIP 放入 `<世界>/shape_shifters_combat/packs/`，无需解压。这个目录只读取直接放入的 ZIP。服主提供的包在默认配置下就能使用。
3. 启动服务器或重新打开存档。世界已经运行时，由有权限的管理员执行 `/reload`。仅加了这个示例时，在服务器日志里查找 `Loaded combat definitions for new matches: 30 forms, 21 cards, 8 bonds`。
4. 右键棋盘，确认来源后点「同意下载并使用」。进入「房间模式」，按提示确认本房的包，再点「准备开局」。单人也能试，空位会补人机。
5. 首店前三格应是铜灯精灵，后两格依次是豹猫、悦灵。花 6 金锭买齐前三格就能合成二星。它能攻击两格内的敌人，通常每两步出手一次，第三次出手施放「铜灯护焰」。

想让铜灯精灵正常随机出现，可以在自己制作的副本中去掉示例的 `data/shape_shifters_combat/shape_shifters_combat/rules.json`。保留其余文件，重新打包、替换原 ZIP 后再重载。

## 服主如何组合多个包

加载顺序从先到后如下。后加载的包能覆盖前面包的同名字段。

| 顺序 | 来源 | 用途 |
| --- | --- | --- |
| 1 | 模组内置定义 | 每种模式都有这份基础内容 |
| 2 | `<世界>/datapacks/` 中已启用的数据包 | 按 Minecraft 的数据包优先级读取对战 JSON，原有平衡包可以留在这里 |
| 3 | `<世界>/shape_shifters_combat/packs/` | ZIP 按文件名升序加载。建议用 `01-base.zip`、`02-lantern.zip`、`90-balance.zip` 这样的前缀固定顺序 |
| 4 | 房主选择的 ZIP | 仅在该房间内最后应用。独立模式跳过第 2、3 步 |

同一 ID 的顶层字段逐项覆盖。技能类型不变时，`params` 可以只改某个参数。数组和其他嵌套对象整体替换。同一路径的美术文件使用最后一份。比如 `02-lantern.zip` 提供铜灯精灵，`90-balance.zip` 只在 `data/lantern/shape_shifters_combat/forms/lantern.json` 中写 `{"health":200}`，一星生命就变为 200，原技能和模型仍然保留。

普通世界数据包适合复用已有外观。需要随棋盘同步新模型、贴图或动作时，请把整套 ZIP 放在第 3 步的目录，避免同一份包在两个目录重复加载。用 `/datapack list enabled` 能看到 Minecraft 管理的数据包。模组自己的 ZIP 请通过日志、房间选择列表和新局内容核对。

**重载会影响等待中的玩家。** 成功重载后，未开局的房间恢复为新的服务器配置，已准备的成员需要重新准备，排队的棋手需要重新加入匹配。正在进行的棋局保留开局时的内容。若重载失败，服务器保留上一次成功加载的内容。首次启动就失败时，先修好报错并成功重载，才能开局。

## 开放房主选包

服务端首次启动时会在 `config/shape_shifters_combat.json` 生成默认配置。单人游戏使用当前游戏实例的 `config/` 目录。

```json
{
  "allow_room_packs": false,
  "max_pack_mib": 8
}
```

把 `allow_room_packs` 改为 `true` 并执行 `/reload`，即可允许好友房间和大师挑战的房主选择、上传或排除对战包。公开匹配始终沿用服务器配置。保留两个字段，`max_pack_mib` 填 1 至 16 的整数，限制每个源 ZIP 和最终发给玩家的 ZIP。多个源包各自都合格时，合并后的包仍可能超限。

## 房主选包与临时排除

在房间等待界面点顶栏「对战包」或「同步对战包」。如果已经进入开局倒计时，先点「取消匹配」。只有当前房主能改包。

| 按钮 | 本房采用的内容 |
| --- | --- |
| 沿用服务器 | 恢复所有服务器包，同时撤销本房的排除项和自带内容 |
| 房主独立包 | 内置内容加房主选中的一个 ZIP。需要的自定义棋子、技能和美术要随包提供 |
| 在服务器上叠加 | 保留勾选的服务器包，按原顺序加载，最后可追加一个房主 ZIP |

- **上传自己的包**。在「房主独立包」或「继续添加房主 ZIP」中点「打开文件夹」，把 ZIP 放进房主本人电脑的 `<游戏目录>/shape_shifters_combat/room-packs/`。点「刷新」→「选择」→「确认应用」。确认前检查压缩包里只有愿意交给服务器、允许分享给成员的内容。
- **只排除整个包**。点「在服务器上叠加」，把要跳过的包从「[x] 保留」切换到「[ ] 排除」，再点「仅应用所选服务器包」→「确认应用」。不需要上传空 ZIP。排除只对本房生效，服主的源文件和其他房间保持原样。
- **只移除一条定义**。例如想保留其他内容、单独移除内置蝙蝠，可在叠加 ZIP 的 `data/shape_shifters_combat/shape_shifters_combat/forms/bat.json` 中写 `{"enabled":false}`。若某个包仍在首店或效果中引用这枚棋子，需要一并修改引用。移除整包时同样要检查其他包是否依赖它。

服务器校验通过后，全房成员重新确认并准备，房主最后确认。变更被拒绝时原方案仍然有效。若自带包的房主在开局前离开，剩余成员会恢复服务器方案。

## 玩家确认与清理下载

有额外 ZIP 时，先核对包名、来源、大小和 SHA-256。点击「同意下载并使用」后，客户端通过当前游戏连接接收并校验文件。相同内容已缓存时，点击「使用已下载的包」即可复用。也可以选「暂不同意，留在这里」，之后从顶栏重新同步。未加载所需包时，无法加入匹配、准备或开局。

对战包只用于棋盘，保留已有的本地和服务器资源包。服务器会把合并后的定义、用到的自制美术和许可声明打包，下载界面上的 SHA-256 对应这份合并结果，可能与房主原始 ZIP 不同。

在「对战包」→「管理下载」中查看本机缓存，选未使用的副本并确认「删除」。使用中的包或同步期间无法删除。缓存位于 `<游戏目录>/shape_shifters_combat/downloads/`，包括按哈希命名的 ZIP 和同名信息文件。清理缓存只影响本机，下次使用需重新下载。制作和更新时请保留 `room-packs/` 中的原始 ZIP。

## 打包与自检

管理员可在游戏里运行 `/combat check`，检查当前已加载的世界数据与磁盘里的对战包能否组合。该命令需要 2 级权限，会报告可用形态、增益卡、羁绊、同步包字节数和来源。它不会替换当前内容。要刷新普通世界数据包或让校验通过的对战包正式生效，请执行 `/reload`。

在对局中损坏或移除缓存并按 F3+T 重载时，客户端会关闭棋盘。服务器上的棋局继续进行，输入 `/combat room` 并同意重新同步即可回到原局。不要用 `/combat leave` 代替收起棋盘，离席会由电脑接管。

规则、棋子和技能的写法见[数据包编写指南](data-packs.md)。新棋子可在 `style` 中直接引用已有外观 ID，也可以参照[自制模型与动画](custom-models.md) 用 `"preset":"custom"` 定义自己的外观。

```text
lantern-battle-pack.zip
├── LICENSE
├── pack.mcmeta
├── data/
│   ├── lantern/shape_shifters_combat/
│   │   ├── forms/lantern.json
│   │   ├── skills/lantern.json
│   │   └── styles/lantern.json
│   └── shape_shifters_combat/shape_shifters_combat/rules.json
└── assets/lantern/pieces/
    ├── lantern.geo.json
    ├── lantern.png
    ├── lantern_glow.png
    └── lantern.animation.json
```

ZIP 中使用 UTF-8 JSON，资源路径用小写英文、数字、下划线、短横线、点和正斜杠。例如 `lantern:pieces/lantern.geo.json` 对应 `assets/lantern/pieces/lantern.geo.json`。模型、动画和贴图分别使用 `.geo.json`、`.animation.json`、`.png`。可在根目录附带 `pack.mcmeta`、`pack.png` 及 `LICENSE`、`NOTICE`（后两者可加 `.txt`）。不要混入脚本、JAR、音频、工程文件或系统生成的隐藏文件。

| 校验项 | 限制 |
| --- | --- |
| 服务器包与名称 | 最多 128 个可选来源，每个名称最多 180 个字符。服主目录内的源 ZIP 合计最多 32 MiB |
| 每个 ZIP | 最多 512 个条目，路径最长 256 个字符。展开后每个文件最多 2 MiB，合计最多 32 MiB |
| 对战定义 | 合并后的整套 JSON 最多 196608 个字符。ZIP 内单个 JSON 最多嵌套 64 层，禁止重复键 |
| 许可和署名文件 | 每份最多 64 KiB，使用 UTF-8 纯文本 |
| 自制外观 | 每张 PNG 每边最多 1024 像素。每个模型最多 256 根骨骼、512 个立方体。更多限制见[模型指南](custom-models.md) |

有源码和 JDK 17 时，在项目根目录打开 PowerShell 就能检查内容，无需启动游戏。首次构建可能需要下载 Gradle 依赖。下面三条命令分别检查示例目录、已生成的 ZIP 和按指定顺序叠加的两个包。

```powershell
.\gradlew.bat checkBattlePack "-Ppack=examples/lantern"
.\gradlew.bat checkBattlePack "-Ppack=build/distributions/lantern-battle-pack.zip"
.\gradlew.bat checkBattlePack "-Ppack=examples/lantern,D:/combat/90-balance.zip"
```

第三条命令中的第二个路径请换成自己的补丁。自检从内置内容开始，按逗号分隔的顺序加载提供的目录或 ZIP，使用默认 8 MiB 限制，不读取正在运行的世界配置。通过时会打印 `PASS`、定义数量、美术文件数、合并包字节数和 SHA-256。仍需进游戏检查动作和实际对战效果。

## 常见问题

| 现象 | 先检查 |
| --- | --- |
| 重载后没变化 | 搜索服务器日志中的 `Rejected combat data`。核对世界目录和 ZIP 根目录，再开新局检查。只用 F3+T 无法重载服务器定义 |
| 找不到房主 ZIP | 确认服主已开放选包，当前玩家是房主。用「打开文件夹」确认实例目录，直接放入 ZIP 后点「刷新」 |
| 提示 `unknown` 或 `invalid recruit` | 从报错的文件、字段和包名查起。恢复被排除的依赖包，或修正 ID 和首店列表 |
| 提示 `missing assets/` | 比对外观中的命名空间、相对路径和文件后缀。检查提供美术的 ZIP 是否被排除 |
| 提示 `Resolved pack exceeds` | 检查合并包大小，减小贴图或动画，必要时由服主调整 `max_pack_mib` 并重载 |
| 缓存校验失败或同步中断 | 等同步结束，进入「管理下载」删除出错的闲置副本，再从顶栏同步。若提示更新模组，核对所有人的 JAR |

## English summary

Place `lantern-battle-pack.zip` in `<world>/shape_shifters_combat/packs/` and run `/reload`. Enabled world data packs load first, then server ZIPs in ascending filename order. Active matches retain their rules.

Set `allow_room_packs` to `true` in `config/shape_shifters_combat.json` to let private and Master room hosts choose **Use Server Packs**, **Host Pack Only**, or **Customize Server Packs**. Hosts can exclude server packs without adding a ZIP, or select one from `<game>/shape_shifters_combat/room-packs/`. Players review the source and confirm before downloading or reusing a pack. Remove unused copies through **Battle Packs → Downloads**.
