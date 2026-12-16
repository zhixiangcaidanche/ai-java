# 批量去水印工具

本地 CV 流水线，不上传任何图片到第三方服务。

## 安装

```bash
cd /Users/zhixiangcaidanche/Desktop/idea
python3 -m venv .venv-wm
.venv-wm/bin/pip install pillow numpy opencv-python-headless
```

## 四种模式

| 模式 | 适用场景 | 原理 |
|---|---|---|
| `batch` | 一批图**同一个位置**都有同一水印（整图平铺水印、平台logo） | 跨图相关性还原水印轮廓 → 反解混合模型 |
| `region` | 水印是**局部**的（右下角logo、底部文字条） | 定位区域 → 周边像素填充修复 |
| `tile` | 水印在**单张图内**平铺重复（轴对齐） | 瓦片对齐 → 跨瓦片相关性 → 整图反解 |
| `crop` | 只想裁掉 | 直接裁剪，零残留 |

### 1. batch —— 整图 / 固定位置水印

```bash
.venv-wm/bin/python wm_tool/remove.py batch <图片目录> --out <输出目录> --detect
```

自动检测水印轮廓与不透明度。若水印是**局部**的，工具会自动改走填充修复（logo 常混有深浅两种笔画，单极性反解不适用）。

可选：`--alpha 0.2` 手动指定不透明度、`--region x,y,w,h` 或 `--mask m.png` 指定范围、`--fill` 回填实心水印内部。

### 2. region —— 局部水印

```bash
# 视觉模型自动定位（最准，推荐）
.venv-wm/bin/python wm_tool/remove.py region <图片目录> --out <输出目录> --vlm

# 纯 CV 从整批图里定位
.venv-wm/bin/python wm_tool/remove.py region <图片目录> --out <输出目录> --auto-region

# 人工精确指定
.venv-wm/bin/python wm_tool/remove.py region <图片目录> --out <输出目录> --region x,y,w,h
```

`--vlm` 只调用一次视觉模型定位（整批共用），随后本地填充修复。
也可用 `--mask m.png` 指定掩膜。
保护规则：填充面积超过画面 30% 会直接拒绝，避免糊掉整张图。

也可以单独跑定位器拿坐标：

```bash
.venv-wm/bin/python wm_tool/vlm_region.py <某张图> --mask /tmp/m.png
# 输出: REGION 332,428,164,68
```

### 3. tile —— 单图内平铺水印

```bash
.venv-wm/bin/python wm_tool/remove.py tile <图片目录> --out <输出目录>
```

### 4. crop —— 裁掉

```bash
.venv-wm/bin/python wm_tool/remove.py crop <图片目录> --out <输出目录> --region x,y,w,h
```

### 5. ai —— AI 重绘兜底

CV 反解残留明显时，用图像模型把水印区域重画掉：

```bash
.venv-wm/bin/python wm_tool/ai_remove.py <图片目录> --out <输出目录> --limit 5
```

**注意**：这条路径会**重新生成画面内容**，不是无损的，且会消耗模型额度。
只适合"能接受轻微画质变化"的场景；商品图、文字截图请优先用 `region` / `crop`。

## 实测效果

合成水印（18 张真实内容图，PSNR / SSIM 对比原始无水印图）：

| 场景 | 不处理 | batch | tile | region(CV定位) | region(视觉模型) | region(人工框) |
|---|---|---|---|---|---|---|
| 旋转平铺文字水印 α=0.20 | 30.59 / .955 | **33.35** | 30.59 | 拒绝执行 | — | — |
| 轴对齐平铺文字水印 α=0.20 | 27.40 / .904 | **29.50** | **27.94** | 拒绝执行 | — | — |
| 右下角 logo 水印 α=0.28 | 30.33 / .981 | **33.42** | 30.33 | **33.42** | **35.63** | **35.88** |

上限参考：若水印轮廓与不透明度已知（人工提供掩膜），`batch` 可达 **49.3 dB**，接近无损。

结论：
- **整图平铺水印** → `batch`，约 +2～3 dB，肉眼基本看不出残留。
- **局部 logo** → `region --vlm`，约 +5.3 dB；人工框选 +5.5 dB，视觉模型已几乎追平。
- 水印轮廓越规整（实心色块 / 纯文字）、批次越大（≥10 张）、水印越淡，效果越好。
- 混合深浅笔画的水印（白底黑字 logo）走 `region` 填充，不要走 `batch` 反解。
- 背景越复杂，`region` 的填充痕迹越明显；此时优先考虑 `crop`。

## 自测

```bash
.venv-wm/bin/python wm_tool/selftest.py
```

自动生成带真值的水印数据集，跑全部模式并输出 PSNR/SSIM。

## 文件

- `wm.py` —— 核心算法（跨图互相关、混合模型反解、瓦片检测、填充修复）
- `remove.py` —— 命令行入口（batch / region / tile / crop）
- `vlm_region.py` —— 用视觉模型定位水印区域
- `ai_remove.py` —— AI 重绘兜底
- `selftest.py` —— 带真值的量化验证
- `make_demo.py` —— 生成前后对比图
- `detect.py` —— 早期版本的水印瓦片探测器（保留备查）

## 已知限制

- 整图平铺水印的**形状定位精度**是瓶颈：自动模式下水印会明显变淡但仍可见残影
  （+2～3 dB）。若能提供水印掩膜（`--mask`），反解质量可达 49 dB，接近无损。
- 背景复杂的局部水印，填充修复可能留下涂抹痕迹，此时优先 `crop`。
- 视觉模型定位比纯 CV 准，但依赖连接器服务（偶发超时，脚本已内置重试）。
