# 同步切片接收批帧

诊断接收器有两种消费方式。需要把记录放入队列或交给其他线程时，用 `BatchTraceTransport.receiver`，它为每条记录分配独立数组。当场解析或写入时，切片入口可以直接使用输入帧的字节。

## 同步处理每条记录

```java
JsonLineTraceTransport.SlicedRecordWriter receive =
        BatchTraceTransport.slicedReceiver(parser, 65_536, 128);
receive.writeRecord(frame);
```

`parser` 是调用方提供的 `SlicedRecordWriter`，在 `writeRecord(byte[], offset, length)` 内同步消费。接收器先检查完整帧，再按顺序交付。调用期间保持原帧不变。需要保留某条记录时，在回调返回前复制对应区间。

## 同步处理整个批次

当下游需要为一个批次复用一个资源时，使用 `slicedBatchReceiver`。回调可用 `size()` 和 `recordLength(index)` 检查记录数与长度，再用 `writeRecords(writer)` 顺序消费。批对象和它借用的字节都在回调内使用。

API102 模块侧已有追加流 opener 时，可以直接使用文件写入器的接收入口。

```java
ModuleRemoteTraceWriter102 file =
        new ModuleRemoteTraceWriter102("trace.jsonl", 8192, appendOpener);
JsonLineTraceTransport.SlicedRecordWriter receive =
        file.slicedBatchReceiver(65_536, 128);
receive.writeRecord(frame);
```

`appendOpener` 提供已经定位到追加位置的流。文件接收器会在打开流前核验所有记录的大小，有效批次共用一个流，按序写入、刷新并关闭。写入中途异常会传播，已经写入的前缀可能保留。对 `ModuleRemoteTraceWriter102` 使用逐条切片入口会逐条打开流，因此这里使用整批入口。

## 与编码会话配对

```java
try (BatchTraceTransport.Session session = BatchTraceTransport.newSession(receive)) {
    tracker.deliverBatch(session, 128);
    tracker.deliverBatch(session, 128);
}
```

此例在同一后台线程创建、使用和关闭会话。记录上限需要和接收端匹配，帧大小与每条记录大小也分别有上限。压缩和 Binder 配对维持原有线路限制，切片接收节省的是拿到帧之后的 Java 数组和复制。

已有压缩接收链路时，可把切片接收器交给 `codec.decodingWriter(receive)`。codec 负责解码，接收阶段借用返回的明文帧。完整的同线程配对见 [Java 样例](../../verification/joint-snippets/TraceSliceQuickStart.java)。

## 本轮测量

JDK17 JMH 以相同 128 条记录和相同同步消费为输入。两次 fork，每次预热 2 轮、测量 3 轮，记录 GC profiler 的每批分配。下表的往返包括本地会话编码。

| 路径 | 独立数组 | 整批切片 |
| --- | --- | --- |
| 仅接收，每批平均耗时 | 3.524 µs | 0.595 µs |
| 仅接收，每批分配 | 34,872 B | 540 B |
| 本地往返，每批平均耗时 | 31.455 µs | 22.144 µs |
| 本地往返，每批分配 | 67,081 B | 528 B |

这些数字对应同步的小型宿主工作负载。文件接入测试另行检查每批一次开流、一次刷新、一次关闭以及超限记录的行为。现场的文件系统、跨进程 Binder 与业务解析仍有各自的开销。
