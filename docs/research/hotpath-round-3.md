# 热路径优化第 3 轮（调用帧与 after 结果的对象大小）

范围：hook-core 的 `InvocationFrame` 与 `Dispatcher`。公开 API、后端 SPI、在途计数和诊断传输不变。
**所有数字均为主机 JDK 17 x86-64 微基准，不是 ART、设备或框架证据。**

## 1. 改动

承接[第 2 轮](hotpath-round-2.md) §7 的两个候选。

1. **提前结果与 `proceed` 结果共用一个字段。** 显式提前结果始终优先，所以只需保存胜出的一方；状态由枚举引用
   改为 byte。
2. **after 阶段的结果存入 frame。** 不再为每次调用单独创建 32 B 的 `ResultSlot`。多回调路径直接由
   `AfterBorrow` 读写 frame；单 after 另建一个 16 B 的 `ResultView`，只实现 `InvocationResult`。
3. **`AfterBorrow` 改为静态嵌套类**，不再重复保存外部 frame 引用。HotSpot 上因对齐仍为 24 B。

| 对象（JOL，HotSpot） | 改前 | 改后 |
|---|---|---|
| `InvocationFrame` | 64 B | 56 B |
| 单 after 的结果对象 | 32 B | 16 B |
| 多回调路径的结果对象 | 32 B | 无 |

## 2. 保持不变的合同

- 下游可以在 `proceed()` 期间经仍有效的 around 借用设置提前结果。该结果仍然优先，`proceed()` 返回值与
  `proceedState()` 仍反映下游的真实结果。
- 单 after 仍满足 `invocation != result`；before、around 与 frame 视图仍不实现 `InvocationResult`。
- after 结果与提前结果分开存放：after 回调把 invocation 强转后设置提前结果，不影响最终返回值。
- 借用寿命、线程检查、致命事件和双失败时保留原异常的规则不变。

第一条和第三条由 `AroundEarlyProceedTest` 的新用例覆盖，这些用例在改前实现上同样通过；去掉第一条的
覆盖保护后，对应用例按预期失败。`apiCheck` 基线只有包内可见的 `ResultSlot` 换成 `ResultView`。

## 3. 分配（`-XX:-DoEscapeAnalysis`，MONO，FLYWEIGHT）

| 形状 | 改前 B/op | 改后 B/op |
|---|---|---|
| 单 before NO_ARGS / READ_ARGS_VIEW | 64 | 56 |
| 单 before READ_ARGS / MUTABLE_ARGS + set | 88 | 80 |
| 单 before ENTRY_SNAPSHOT | 112 | 104 |
| 单 after | 96 | 72 |
| before + after | 144 | 104 |
| before + after（READ_ARGS） | 168 | 128 |
| AROUND proceed | 88 | 80 |

## 4. 时延

方法：新旧类路径交替运行 3 轮（第 2 轮倒序），每轮每形状 1 fork，`-wi 3 -i 5 -w 1s -r 1s -prof gc`，数值为全部测量
迭代的中位数（n=15）。每次启动前采样的主机 CPU 占用为 4%–46%，第 1 轮噪声明显。

| 形状 | MEGA 改前 → 改后 ns | MONO 改前 → 改后 ns |
|---|---|---|
| 单 before NO_ARGS | 16.6 → 15.7 | 11.8 → 11.0 |
| 单 before READ_ARGS_VIEW | 15.6 → 16.3 | 11.6 → 11.4 |
| 单 before READ_ARGS | 22.0 → 18.8 | 14.5 → 15.0 |
| 单 before ENTRY_SNAPSHOT | 27.6 → 24.6 | 21.5 → 19.7 |
| 单 before MUTABLE_ARGS + set | 20.1 → 19.4 | 18.2 → 19.4 |
| 单 after | 21.1 → 18.3 | 18.9 → 11.1 |
| before + after | 26.2 → 23.6 | 19.7 → 17.9 |
| before + after（READ_ARGS） | 31.5 → 28.9 | 24.0 → 21.6 |
| AROUND proceed | 19.2 → 18.3 | 17.9 → 17.3 |
| `beforeArgs` | 16.3 → 16.7 | 11.2 → 11.5 |
| `beforeMutableArgs` + set | 20.7 → 19.5 | 18.2 → 20.6 |

单 after 在 MONO 下的分配由 96 降到 0 B/op，说明 HotSpot 此时能完全消除这条路径的对象；不能据此推断 ART 也能。

### 4.1 偏慢形状的复测

上表 MONO 下两个改参形状偏慢（+6.8%、+13.4%），因此对它们及相近形状另做 6 轮交替复测（偶数轮倒序，其余参数相同，
n=30）。启动前采样的 CPU 占用为 0%–67%。

| 形状 | MEGA 改前 → 改后 ns | MONO 改前 → 改后 ns |
|---|---|---|
| 单 before READ_ARGS_VIEW | 15.0 → 15.3 | 11.2 → 11.3 |
| 单 before READ_ARGS | 19.4 → 19.3 | 14.6 → 14.5 |
| 单 before MUTABLE_ARGS + set | 20.2 → 19.1 | 18.7 → 18.2 |
| `beforeArgs` | 15.7 → 15.4 | 11.2 → 11.2 |
| `beforeMutableArgs` + set | 19.8 → 19.6 | 18.6 → 18.3 |

偏慢没有重现，判断为噪声。这些单 before 形状的时延应视为持平，收益主要是分配减少；时延收益集中在带 after 的形状。
带 after 的形状没有参加本次复测，其数值仍只来自上面的 3 轮。

## 5. 限制

- 未在 ART、真实 101/102 框架或设备上测量性能，ART 上的对象大小也未验证。含本轮改动的构建只在一台 Android 17 设备
  （LSPosed 2.2.2，API 102）上通过了一次[功能 cell](../device-cell.md)，该结果不是性能证据。
  协议版本 3 的 cell 随后在同一设备上以 101、102 两个后端各通过一次，覆盖 after、before+after、around 与提前结果加 after。
- 只测了单线程；在途计数未改动，未重跑多线程扩展测试。
- NO_ARGS 单 before 仍会创建 frame。
