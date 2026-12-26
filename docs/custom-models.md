# 给棋子制作自定义模型

[铜灯精灵](../examples/lantern) 是一份可以直接修改的示例。它包含 6 根骨骼、21 个立方体、两张 64×64 PNG 和 4 段动作。使用 `custom` 外观时，无需创建 SSC 形态配置或 PlayerAnimator 动作。模组本身的依赖保持不变。

## 从静态模型开始

在 Blockbench 建立基岩版实体模型，用立方体搭出主体。让棋子站在 Y=0 附近，脸朝 -Z，身体在 X=0 左右对称分布。把准备独立运动的部位分到不同骨骼中，例如灯身、提环、左右翅膀和脚。给每根骨骼取一个唯一名称，把轴心放在关节上。导出几何 JSON 与一张 PNG。

将几何和贴图放进棋子包的 `assets/lantern/pieces/` 目录。在 `data/lantern/shape_shifters_combat/styles/lantern.json` 中写入以下内容。

```json
{
  "preset": "custom",
  "model": "lantern:pieces/lantern.geo.json",
  "texture": "lantern:pieces/lantern.png"
}
```

在[棋子定义](../examples/lantern/data/lantern/shape_shifters_combat/forms/lantern.json)中设置 `"style": "lantern:lantern"`。把 `lantern` 换成自己的命名空间时，记得同时改目录名和引用。资源路径使用小写英文、数字、下划线、连字符或点。模型、贴图和动画都放在各自命名空间的 `pieces/` 下。给新外观使用独立 ID 可以避免继承已有外观的 `motion` 等字段。

- [几何文件](../examples/lantern/assets/lantern/pieces/lantern.geo.json)含一个 `minecraft:geometry` 条目。填写 `description.texture_width` 和 `texture_height`，数值使用 UV 画布的宽高。支持盒 UV 和分面 UV。分面时为每个绘制的面提供 `uv` 和 `uv_size`。
- [主贴图](../examples/lantern/assets/lantern/pieces/lantern.png)使用透明裁切。想让玻璃在暗处发亮，可增加 `"glow": "lantern:pieces/lantern_glow.png"`。[发光贴图](../examples/lantern/assets/lantern/pieces/lantern_glow.png)沿用同一套 UV，只保留需要发亮的像素，其余区域透明。这个图层不会照亮周围方块。
- 棋盘根据待机第 0 帧的尺寸确定展示大小，后续跳跃和升空保留相对位移。没有动画时使用建模姿势。可省略 `voice` 和 `pitch`，默认是 `minecraft:block.amethyst_block.chime`、1.0。声音引用客户端已有音效事件。

## 加入动作

在 Blockbench 为同一套骨骼创建动画，导出[动画文件](../examples/lantern/assets/lantern/pieces/lantern.animation.json)。再按[完整外观示例](../examples/lantern/data/lantern/shape_shifters_combat/styles/lantern.json)加入 `animations` 和 `clips`。名称区分大小写，可使用中文。若片段名正好是 `idle`、`walk`、`attack` 或 `cast`，相应映射可省略。至少要匹配一段动作，明确写出的映射必须存在。

| 动作 | 示例名称 | 缺少该动作时 |
| --- | --- | --- |
| 待机 `idle` | `lantern.idle` | 使用建模姿势 |
| 行走 `walk` | `lantern.walk` | 保留待机 |
| 普攻 `attack` | `lantern.attack` | 保留当前基础姿势 |
| 施法 `cast` | `lantern.cast` | 优先复用普攻 |

每段动作设置正数 `animation_length`，单位为秒。待机和行走建议用 `"loop": true` 并让首尾一致。普攻会缩放到 0.68 秒，施法缩放到 0.82 秒，棋盘在开始后 0.205 秒判定命中。示例直接按这两个时长制作，让普攻前冲、施法升空都在第 0.205 秒到达关键姿态。更换片段时长后，把普攻接触点放在全长约 30% 处，施法接触点放在 25% 处。

动作只需写实际变化的通道，未写的通道保留当前基础动作。支持数值三轴 `rotation`、`position`、`scale`，等比缩放也可写一个数。可使用常量数组、按秒命名的关键帧，以及 `post` 搭配可选 `pre`、`lerp_mode` 的关键帧。也支持 `vector` 与 `easing`。插值限 `linear` 和 `catmullrom`。请把表达式、其他缓动和事件轨道转换成数值运动或移除。动画文件里的未使用片段也会校验。

## 排查导入错误

错误信息包含棋子和资源 ID。依次检查文件名、骨骼名、片段名和时间点。比如 `0` 和 `0.0` 被视为同一时间。骨骼父级必须存在，父子关系不能成环。损坏的自制资源会使整份变更被拒绝。修改示例后重新打包并应用，客户端只在棋盘专用纹理槽里使用这些图片。

| 检查项 | 上限 |
| --- | --- |
| 单个模型 | 256 根骨骼，32 层父子关系，512 个立方体 |
| UV 画布与 PNG | UV 每边 1 至 4096，PNG 每边 1 至 1024 像素 |
| 单个动画文件 | 64 个片段，每段最长 3600 秒，每条通道最多 1024 个关键帧 |
| 动画及几何数值 | 绝对值不超过 65536，动画缩放范围 0 至 8 |
| 当前对局全部自制外观 | 4096 根骨骼，8192 个立方体，65536 组关键帧，去重后 8388608 个纹理像素 |

同一套外观可供多枚棋子复用。若给同一模型配上不同外观，几何和动作会分别计入总量。关于数据包结构与对局参数，请参阅[棋子包说明](data-packs.md)。
