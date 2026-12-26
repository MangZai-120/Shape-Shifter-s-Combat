# 幻形者大战数据包编写指南

**服主快速入口**　只改玩法可以继续用世界数据包。要给棋子加自己的模型、贴图和动画，请先看[对战包安装、同步与管理](battle-packs.md)、[自制模型与动画](custom-models.md)和[铜灯精灵示例](../examples/lantern)。

适用于 Minecraft Java 1.20.1、Fabric、幻形者大战 1.1.3。服务器和每位玩家都需要这一版模组以及前置。数据包放在服务器世界中，单人游戏放在对应存档中。服主修改平衡、添加棋子或设计加成卡时，无须重新编译模组。

## 先试一盘

1. 使用构建产物 `build/distributions/frostbound-datapack.zip`，或将 [霜铃试炼](../examples/frostbound) 文件夹复制到 `<世界>/datapacks/`。只保留一种安装方式，压缩包根目录要能直接看到 `pack.mcmeta` 和 `data`。
2. 执行 `/reload`，用 `/datapack list enabled` 检查数据包。服务器日志应有 `Loaded combat definitions for new matches: 31 forms, 22 cards, 9 bonds`。新建一局，首店固定有三枚霜铃狐、一枚霜卫、一枚雪狐。
3. 花 6 金锭买齐霜铃狐，合成二星，再花 2 金锭买霜卫。两者上阵激活霜盟第二档。霜铃狐和雪狐共用模型，各自合星。只算示例羁绊时，二星霜铃狐有 321 生命，一星霜卫有 271 生命。
4. 交战时，霜铃狐施放冰铃回响，追加伤害、给自己护盾并在敌人附近召出一只恼鬼。霜卫沿用胡狼的技能，召出两只小狼。抽到「追赏」后，每轮第一次击杀非召唤敌人会奖励 1 金锭并治疗击杀者。示例提高了这张卡的权重，仍有可能抽不到。
5. 关闭示例包再执行 `/reload`，新局恢复内置首店。已开局的棋手继续按该局开始时的规则游玩。旧局临时收起再打开仍然沿用原值。

## 只改恼鬼属性

新建一个目录 `my_balance`。写入以下两个 UTF-8 文件，目录整体放在世界的 `datapacks` 里。

**my_balance/pack.mcmeta**

```json
{
  "pack": {
    "pack_format": 15,
    "description": "我的幻形者大战平衡包"
  }
}
```

**my_balance/data/shape_shifters_combat/shape_shifters_combat/forms/vex.json**

```json
{ "health": 68, "attack": 16 }
```

这会把每只一星恼鬼改为 68 生命、16 攻击，保留原来的首击倍率 150%。未经减伤的一星首击为 24。模组内置值仍是 60、15 和 22。只改首击倍率时，另写 `data/shape_shifters_combat/shape_shifters_combat/skills/vex_strike.json`，内容为 `{"params":{"first_damage":165}}`。

## 文件和引用

通用路径为 `data/<命名空间>/shape_shifters_combat/<类别>/<路径>.json`。文件名决定 ID，例如 `data/frostbound/shape_shifters_combat/forms/bell_fox.json` 对应 `frostbound:bell_fox`。引用一律写完整 ID，建议只用英文小写、数字、下划线和短横线。覆盖内置内容时路径里连续出现两次 `shape_shifters_combat` 是正确的，第一处为命名空间，第二处为模组识别的数据目录。

| 类别 | 职责 | 可复制的定义 |
| --- | --- | --- |
| forms | 棋子、召唤物、费用、属性与引用 | [霜铃狐](../examples/frostbound/data/frostbound/shape_shifters_combat/forms/bell_fox.json) |
| skills | 充能、技能逻辑、可调参数与组合动作 | [冰铃回响](../examples/frostbound/data/frostbound/shape_shifters_combat/skills/echo.json) |
| cards | 卡牌类型、图标、抽取条件和效果 | [追赏](../examples/frostbound/data/frostbound/shape_shifters_combat/cards/bounty.json) |
| bonds | 羁绊档位、颜色、图标和各档效果 | [霜盟](../examples/frostbound/data/frostbound/shape_shifters_combat/bonds/frost.json) |
| styles | 已有动作、模型、纹理与叫声 | [雪狐](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/styles/snow.json) |
| rules.json | 唯一全局规则文件，使用内置命名空间 | [对局默认规则](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/rules.json) |

相同 ID 按数据包优先级从低到高覆盖顶层字段，省略的字段保留。技能种类不变时，`params` 按参数名逐个合并。数组和其他嵌套对象整体替换，例如更改一个动作时要写完整 `effects` 数组。用 `null` 清掉可选字段，用 `{"enabled":false}` 移除整条定义。移除前检查首店、费用池和其他定义的引用。全局规则文件必须存在。

所有定义一起校验。加载失败时，模组在日志中写出出错位置并保留最近一次有效内容。首次启动时若数据错误，先修复并成功重载才能开局。排错请搜索 `Rejected combat data`，尤其留意名称拼错、三选一余量不足、无效费用池、错误召唤目标和描述参数。Minecraft 本身完成了重载也要检查这条日志。

多包叠加时，先看报错中的文件名、字段和包名。例如 `skills/sonar.json.params.damage in lower.zip` 指向 `lower.zip` 中的 `params.damage`。即使高优先级的包随后改过同一技能的 `expose_ticks`，仍应回到前一个包修正伤害数值。数组下标从 0 开始，`effects[1].actions[0].form` 指第二条效果中第一个动作的召唤物 ID。若刚排除了一个包，还要确认它提供的棋子、技能、羁绊或外观有没有被保留的包引用。

## 新增棋子

复制 [示例文件](../examples/frostbound/data/frostbound/shape_shifters_combat/forms) 到自己的命名空间。更换路径即可得到独立形态。以下棋子只用内置资源。

```json
{
  "name": { "zh_cn": "林影", "en_us": "Grove Shade" },
  "price": 3,
  "health": 232,
  "attack": 29,
  "reach": "melee",
  "clan": "shape_shifters_combat:grove",
  "role": "shape_shifters_combat:hunt",
  "skill": "shape_shifters_combat:blink",
  "style": "shape_shifters_combat:ocelot"
}
```

- 费用 `price` 取 1 至 4，自动进入对应费用池，电脑棋手也能购买。0 费专供召唤物，必须配 `pack_bite` 或 `vex_strike` 类型的零充能技能。可招募棋子使用充能技能或零充能的首击技能 `exchange`。
- `health` 取 1 至 5000，`attack` 取 1 至 2000。星级倍率先四舍五入，羁绊和卡牌再按整数结算。
- 射程可用 `range` 精确指定 1 至 8 格。1 格为近战，2 至 3 格为远程，4 至 8 格为超远程。旧写法 `reach` 仍可用，`melee`、`ranged`、`long` 分别取 1、3、4 格。新棋子至少填一项。用 `{"range":2}` 覆盖旧棋子会自动改成远程。后续单写 `{"reach":"long"}` 会将射程改成 4 格。同一文件同时填写两项时，格数与类型必须一致。
- `attack_interval_steps` 为两次出手相隔的战斗步数，取 1 至 20，默认 3。若第一步已能攻击，填 2 就会在第 1、3、5 步出手。正常服速下，标准速度每步 0.5 秒，双倍速度每步 0.25 秒。移动、定身和失去目标都可能推迟下一次出手。治疗出手也使用此间隔。
- `shop_weight` 是同费用内的招募权重，取 1 至 10000，默认 1。随机格先按 `shop_chances` 抽费用，再按权重抽棋子。若同费用只有三种棋子，权重为 2、1、1，抽中这个费用后，三者分别有 50%、25%、25% 的机会出现。`opening_shop` 指定的格子始终在各自的列表内等概率抽取。
- `clan` 与 `role` 是两个不同羁绊。相同形态只计一次，备战区与召唤物不计。同一羁绊只取已达到的最高档，不累加低档。新增羁绊超过八个时，在羁绊栏滚轮翻页。
- `skill` 和 `style` 分开选择。林影外观像豹猫，技能沿用契灵的闪现背刺。改成 `shape_shifters_combat:pack` 就能召唤小狼。复制某个技能定义到新 ID 可单独修改其倍率。
- `grade` 可选，最多三个字符。商店与详情显示该品级，例如森冠鹿的 `S`。费用、概率和星级独立配置。
- `short_name` 可选，供备战区等有限空间使用。名字和说明可写普通字符串、中英文字典或 `{"key":"my_pack.form.shadow"}`。使用自定义翻译键时，客户端资源包需要提供对应语言文件。

### 用铜灯精灵验证出手与合星

[铜灯精灵示例](../examples/lantern) 把 [棋子](../examples/lantern/data/lantern/shape_shifters_combat/forms/lantern.json)、[技能](../examples/lantern/data/lantern/shape_shifters_combat/skills/lantern.json) 和 [外观](../examples/lantern/data/lantern/shape_shifters_combat/styles/lantern.json) 放在三个目录中，三者都使用 `lantern:lantern`。复制时也要带上 `assets/lantern/pieces/` 下的模型、贴图、发光层和动画。

1. 只启用这个示例时，[首店](../examples/lantern/data/shape_shifters_combat/shape_shifters_combat/rules.json) 前三格固定为铜灯精灵，后两格依次是豹猫、悦灵。花 6 金锭买前三格即合成二星。调试结束后可以从自己的包里删去这份 `rules.json`，铜灯精灵仍以权重 2 进入普通 2 费池。
2. 铜灯精灵一星有 180 生命、20 攻击，二星有 310 生命、34 攻击。将它放在离敌人两格的位置，观察远程普攻。它每两步出手一次，每第三次出手施放一次「铜灯护焰」。
3. 在没有额外加成、减伤或敌方护盾时，二星施法先给自己 31 点护盾，持续 3 秒，再对同一目标造成 34 点技能伤害和 34 点普攻伤害。自定义 `cast` 动作跟随这次施法播放。

## 新增增益卡和组合效果

把下列内容保存为 `data/my_pack/shape_shifters_combat/cards/ambush.json`。这张卡在第 4 回合以后、棋手达到 4 级时才进入三选一。每枚非召唤棋子每场第一次击杀非召唤敌人时，自己获得盾，并为最虚弱的友军回复生命。

```json
{
  "name": {"zh_cn":"凯旋", "en_us":"Homecoming"},
  "description": {"zh_cn":"每枚棋子首次击杀非召唤物时获得护盾并治疗最虚弱的友军。", "en_us":"Each first non-summon kill shields the killer and heals the weakest ally."},
  "type": "healing",
  "icon": "minecraft:golden_apple",
  "weight": 2,
  "min_level": 4,
  "min_round": 4,
  "effects": [
    {
      "on": "kill",
      "when": {"enemy":"unit"},
      "once": "piece",
      "actions": [
        {"op":"shield_percent", "amount":12, "target":"self", "ticks":60},
        {"op":"heal_percent", "amount":10, "target":"lowest_ally"}
      ]
    }
  ]
}
```

- `type` 为分类。内置 `economy`、`offense`、`defense`、`healing`、`summoning`，也可用自定义双语对象。分类不影响抽取。
- `weight` 是相对权重，默认 1，允许 1 至 10000。可选 `min_level`、`max_level`、`min_round`、`max_round`，含起止值。每次按权重不放回抽三张，已选过的卡退出候选池。每个开放的等级和发牌回合至少保留“之前的发牌次数 + 3”张可选卡。
- `effects` 有 1 至 16 条效果。每条在 `on` 时机检查 `when`，满足后按顺序执行 1 至 12 个 `actions`。一条效果下的多个动作共用同一个限次。不同效果独立计数。
- `once` 可省略或写 `none`。写 `player` 时每轮全队一次，写 `piece` 时每枚棋子每场一次。经济事件只能按棋手限次。持续属性和伤害修正不支持限次。镜像阵容不会给原主发两次奖励。
- 20 刻等于 1 秒。所有动作数值用正整数。倍率填 150 代表 150%，最终按整数计算。

### 触发时机

| on | 时机 | 用法 |
| --- | --- | --- |
| pick | 选中该卡 | 发金锭、经验或刷新次数 |
| round | 换轮开始，常规收入发放前 | 可用 `when.every_round` 限定轮次，2 表示偶数回合 |
| sell | 实际出售 | 金锭奖励计入拖动预览，取消不消耗限次 |
| promote | 每完成一级合成 | 连升二星、三星共结算两次 |
| passive | 棋子加入战斗时 | 装配常驻属性 |
| damage | 每次伤害结算前 | 只用 `damage_percent` 修改增伤 |
| start | 全员落位后，第一步前 | 护盾、初始召唤等，此时没有锁定敌人 |
| attack | 每次攻击或治疗出手 | 普攻与充能出手都可触发 |
| cast | 技能充满并施放时 | 用于组合技能，在本次基础伤害前执行 |
| hurt | 扣除实际生命后且仍存活 | 适合濒危护盾和反击 |
| kill | 击杀结算 | 目标已倒下，可奖励棋手或治疗击杀者 |

前四种时机属于棋手，只能写在卡牌中。战斗中，技能、族群羁绊、职业羁绊、已选卡牌按这个顺序提供效果。卡牌按选择先后生效。

### 条件和目标

多个条件同时满足才触发。没有条件时省略 `when`。

| 字段 | 取值与含义 |
| --- | --- |
| actor | 触发者。默认 `unit` 为正式棋子，另有 `summon` 和 `any` |
| reach | 触发者射程，可写 `melee`、`ranged`、`long`、`ranged_or_long`、`any` |
| form、bond | 指定触发者的形态或所属羁绊 ID |
| enemy | 对方为 `unit`、`summon` 或 `any`。在 hurt 时对方是伤害来源 |
| min_distance、after_ticks | 最短格距、开战后至少经过的刻数 |
| hp_at_most、enemy_hp_below | 自己剩余生命百分比不高于阈值、对方剩余生命百分比严格低于阈值 |
| exposed_or_rooted | 为 true 时要求对方处于易伤或定身保护时间内 |
| every_round | 经济事件专用，回合数必须为所填正整数的倍数 |

`passive` 和 `start` 只接受前四个触发者字段。战斗动作的 `target` 可选 `self` 自身、`enemy` 本次敌人、`lowest_ally` 生命比例最低的己方存活棋子（含自己）、`all_allies` 全体己方、`all_enemies` 全体敌方、`nearby_allies` 自身及周围存活队友、`nearby_enemies` 本次目标及其周围的敌人。后两种接受 `radius`，默认 1。伤害和负面状态默认给敌人，其他动作默认给自己。没有有效目标时跳过对应动作。

以悦灵为例，治疗队友时也会触发 `attack`，充能满时同时触发 `cast`。这次出手没有敌方目标，`enemy` 和 `nearby_enemies` 动作跳过。以自身为中心召唤的小狼仍会出现，并自行寻找敌人。若在 `kill` 事件中用 `enemy` 指定召唤中心，则使用敌人倒下的格子。

### 动作

| op | amount 的含义 |
| --- | --- |
| gold、xp、rerolls | 发给棋手的金锭、经验或免费刷新次数。可接经济事件和主动战斗事件 |
| interest | 仅用于 `round`。每存 `per` 金锭额外获得 `amount` 金锭，最多 `cap` 金锭，与基础利息独立封顶后相加 |
| hp_percent、attack_percent、healing_percent、armor_percent | 常驻的生命、攻击、受治疗增幅和减伤百分比。减伤上限 90% |
| charge、charge_reduction、root_reduction_ticks | 增加充能、降低施法所需层数、减少定身刻数。后两者为常驻属性，增加充能也可用于战斗动作 |
| regen_percent、lifesteal_percent、skill_damage_percent、song_percent | 常驻的普攻自愈、吸血、技能追加伤害、出手治疗最虚弱队友的倍率 |
| damage_percent | 只在 damage 阶段使用，与其他增伤相加 |
| damage、heal_attack | 以触发者攻击为基准的伤害或治疗百分比 |
| heal_percent、shield_percent | 以受益者最大生命为基准的治疗或护盾百分比。护盾可指定 `ticks`，否则读取规则。取较厚的盾和较晚的失效时间 |
| root、expose、burn | 定身、易伤、点燃的持续刻数 |
| summon | 数量 1 至 4，另填 `form` 指向 0 费棋子。以 `self` 或 `enemy` 为中心，继承召唤者星级。可用于 start、attack、cast 和 kill |

卡牌或自定义技能中的召唤动作会尝试在两格内找空位。召唤物不会继续召唤。每场最多为 41 个战斗角色分配编号，包含已阵亡单位。为避免递归反击，同一触发者不能递归进入同一效果。嵌套最多 12 层，每个战斗步骤最多执行 512 个主动动作。

## 自定义技能与羁绊

最简单的新增方式是直接引用现有技能。要组合新技能，复制 [冰铃回响](../examples/frostbound/data/frostbound/shape_shifters_combat/skills/echo.json)，修改 `name`、`description` 和 `effects`。设 `kind` 为 `custom`，`charge` 为 2 至 32，`visual` 可以复用已有技能表现，比如 `snowball`。基础普攻保留，额外动作按声明顺序执行。5 层以上充能使用连续进度条。

原有技能各自保留特殊逻辑。比如 `blink` 的背后选格、`fireball` 的沿途去重、`pack` 和 `call_vex` 的单场召唤。可在 [技能目录](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/skills) 查到各自的 `params`。使用对应模板并指定 `summon` 即可更换召唤对象。未提供的新寻路、动作、事件或新的渲染算法需要扩展 Java。模组不执行数据包里的 Java、命令或脚本。

羁绊使用 `name`、`description`、`icon`、`color` 和 `tiers`。颜色写 `#RRGGBB`，各档的 `count` 从 1 至 6 严格递增，每一档都写完整的 `effects`。现有两条羁绊槽均可引用新增羁绊。将棋子文件的 `clan` 或 `role` 指向新 ID 后才有棋子贡献计数。

### 三种鹿的技能示例

- [鹿角庇护](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/skills/antler_guard.json) 在施法时用 `nearby_allies` 选取以施法者为中心的友方，`shield_percent` 按每位受益者自己的最大生命值计算。
- [雾隐换位](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/skills/mist_exchange.json) 用 `"kind": "exchange"` 和 `"charge": 0` 设置一次性的首击换位。只考虑另一枚存活的敌方远程或超远程正式棋子，按施法者所在六角格计算距离，并列时选择本场战斗编号最小的棋子。交换不转移生命、护盾或充能。
- [万物复苏](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/skills/rejuvenation.json) 用 `heal_attack` 和 `all_allies` 提供全场群疗。调整 `amount` 会同时更新中英文说明中的倍率。

## 说明、模型和音效

翻译键可以从当前文件的数值字段取参数。比如 [树皮甲](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/cards/bark.json) 的说明引用 `effects.0.actions.0.amount`。语言文件使用 `%1$s` 代表第一个参数，`%%` 显示百分号，中英文参数顺序可不同。

```json
{
  "description": {
    "key": "my_pack.guard.description",
    "args": ["params.damage", "params.taunt_ticks"]
  }
}
```

路径以点分隔，数组从 0 开始，也能写 `rules.shield_ticks` 等规则参数。以 `_ticks`、`.ticks` 或 `:seconds` 结尾会将刻数换算成秒。引用的字段必须存在并且是整数。若重新设计整张卡的效果，记得一并替换原说明及其参数。

- 直接引用已有 `style` 时，棋手只需装好依赖。可参考 [原版恼鬼](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/styles/vex.json)、[SSC 雪狐](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/styles/snow.json)、[SSCA 树妖](../src/main/resources/data/shape_shifters_combat/shape_shifters_combat/styles/bough.json)。
- 新外观使用 `preset: custom`。直接填 `model` 和 `texture` 即可制作静态棋子，需要动作时再填 `animations` 和 `clips`。自制美术放在对战包的 `assets/<命名空间>/pieces/` 下。服务器和客户端都要校验通过，客机缺包或未同意时不能参战。
- 原有 SSC 外观配置仍可通过普通世界数据包复用。其 `model` 指向 SSC 模型描述文件，动作组选 `axolotl`、`feral`、`bat`、`allay`、`addon_allay`、`spider`、`deer` 或 `blockbench`。前七组可分别指定 `idle`、`walk`、`attack`、`cast` 动作 ID。旧预设缺失时的替代模型只适用于原有加载路径。
- `voice` 填客户端已有的音效事件 ID，`pitch` 取 0.1 至 2。图标填物品 ID。额外音频或翻译仍应由一般客户端资源包提供，棋盘专用包不会替换全局音乐和翻译。
- 引用不存在的外观 ID 属于数据错误。已配置外观但客户端少了对应文件才使用替代模型。

## 平衡和联机

只有 `data/shape_shifters_combat/shape_shifters_combat/rules.json` 调整整局规则。直接复制需要覆盖的字段即可。

| 字段 | 含义 |
| --- | --- |
| life、starting_gold、starting_level | 棋手初始生命、金锭与等级 |
| first_plan_seconds、plan_seconds、battle_seconds、result_ticks | 首轮布阵、其余布阵、战斗时间上限和结算停留时间，最后一项按刻计算 |
| round_gold、win_gold、loss_rerolls、round_xp | 换轮收入、胜利额外收入、失败免费刷新和经验 |
| interest_per、interest_amount、interest_cap | 基础利息的存款间隔、每档收益和收益上限。默认分别为 10、2、6。前两项为 1 至 999，上限为 0 至 999，设为 0 只关闭基础利息 |
| xp_cost、xp_per_buy、reroll_cost、xp_to_level | 经验价格、每次购买量、刷新价格、1 至 5 级各自升级所需经验 |
| star_percent、sale_copies | 一至三星属性百分比和出售时折算的棋子份数 |
| draft_rounds | 递增的三选一回合列表，最多三次，空数组关闭发牌 |
| loss_damage、draw_damage、damage_interval | 战败和平局基础扣血、每多少回合再加一点。战败另加敌方存活的正式棋子数 |
| shop_chances | 六行依次为 1 至 6 级，四列依次为 1 至 4 费。每行四个整数合计 100 |
| opening_shop | 开局前 0 至 5 个商店格各自的保底形态 ID 列表。未指定的格子照常随机 |
| shield_ticks、root_immunity_ticks、exposed_percent、burn_percent | 默认护盾时长、定身保护时长、易伤增幅、每秒灼烧伤害相对攻击的百分比。将 `burn_percent` 设为 0 时保留灼烧状态并关闭每秒伤害。设为正数时每次灼烧的基础伤害至少为 1 |

换轮时，基础利息和卡牌利息都按发放新一轮收入前的金锭余额计算，未满一档的部分舍去。交战期间的买卖会改变余额。默认规则下，持有「积少成多」并剩余 29 金锭时，本轮利息为 4 + 2 = 6 金锭。即使换轮时「金脉」再给 1 金锭，也不会提前进入 30 金锭档。

每场保留 8 席、最多 6 枚上阵、8 个备战格和最高三星。服务器校验并固定每局定义，购买和出售按 ID 核对，升星通知对其他人隐藏格位。数据量按合并后的 JSON 字符数计，每套定义上限 196608 个字符。请把图片、模型和音频放入资源包。

开发者可用 JDK 17 执行 `gradlew.bat checkCombatData` 验证示例和默认规则，执行 `gradlew.bat build` 同时生成模组 JAR 与示例 ZIP。示例包独立分发，不会随 JAR 自动启用。
