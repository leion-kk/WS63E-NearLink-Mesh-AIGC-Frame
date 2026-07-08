# SLE Mesh 连接诊断指南

## 问题症状

手机能通过BLE给网关发送图片数据，但网关不能通过SLE给节点发送图片数据。

## 诊断步骤

### 1. 检查网关的SLE连接状态

在网关串口查看日志，确认以下信息：

```bash
# 期望看到的日志：
[sle mesh] ===== Mesh node 0x0001 starting =====
[sle mesh] starting Server role...
[sle mesh] starting Client role...
[sle mesh] P11: CLIENT ready, starting SLE announce now
[sle mesh] ===== Mesh node 0x0001 ACTIVE =====

# 检查邻居连接数
[sle mesh] broadcast to X neighbors (exclude conn_id=...)
```

**关键指标**：
- `broadcast to 0 neighbors` → **问题：网关没有连接到任何节点！**
- `broadcast to 1 neighbors` 或更多 → 连接正常

### 2. 检查节点的SLE扫描和连接

在节点串口查看日志：

```bash
# 期望看到的日志：
[sle mesh] ===== Mesh node 0x0003 starting ===== (或 0x0004)
[sle mesh] starting Server role...
[sle mesh] starting Client role...
[sle mesh] P11: CLIENT ready, starting SLE announce now

# 连接建立日志
[sle mesh] CLIENT connected: conn_id=X
[sle mesh] mesh_addr DISCOVERED: conn_id=X → 0x0001 ACTIVE
```

### 3. 检查SLE广播是否正常

**网关端**：
```c
// mesh_main.c:1062
sle_start_announce(1);  // 应该启动SLE广播
```

**节点端**：
```c
// mesh_main.c:1112
sle_uart_start_scan();  // 应该启动SLE扫描
```

## 常见问题和解决方案

### 问题1：网关neighbor_count = 0

**原因**：网关和节点之间没有建立SLE连接

**检查点**：
1. **广播名称匹配**：
   - 网关广播名称：`MESH_ADV_NAME_PREFIX` (mesh_config.h)
   - 节点扫描名称：应匹配 `MESH_ADV_NAME_PREFIX`
   
2. **SLE广播是否启动**：
   ```c
   // mesh_main.c:1039
   sle_uart_server_init(...)  // 初始化Server角色
   
   // mesh_main.c:1062
   sle_start_announce(1);     // 启动广播
   ```

3. **扫描参数是否正确**：
   - 扫描间隔：`SLE_SEEK_INTERVAL_DEFAULT = 100` (62.5ms)
   - 扫描窗口：`SLE_SEEK_WINDOW_DEFAULT = 100`

### 问题2：节点无法发现网关

**原因**：扫描过滤或地址匹配问题

**检查点**：
1. **Mesh地址配置**：
   ```c
   // mesh_config.h
   #define MESH_NODE_ADDR  0x0001  // 网关
   #define MESH_NODE_ADDR  0x0003  // 4寸屏节点
   #define MESH_NODE_ADDR  0x0004  // 7.3寸屏节点
   ```

2. **连接限制**：
   ```c
   // mesh_config.h
   #define MESH_MAX_SERVER_CONN    3  // 最多3个Server连接
   #define MESH_MAX_CLIENT_CONN    2  // 最多2个Client连接
   #define MESH_MAX_CONNECTIONS    5  // 总连接数
   ```

### 问题3：连接建立后立即断开

**原因**：双向连接冲突或僵尸连接清理

**检查点**：
1. **P22a: 双向连接消除**：
   ```c
   // mesh_transport.c:505-518
   // 检测同一mesh_addr是否已有另一方向的连接
   ```

2. **P7: 僵尸连接清理**：
   ```c
   // mesh_transport.c:722-795
   // MESH_ZOMBIE_TIMEOUT_MS = 60000 (60秒无数据自动断开)
   ```

3. **P10: Server notify延迟**：
   ```c
   // mesh_transport.c:372-375
   // notify_ready_ms 窗口内静默丢弃发送请求
   // MESH_SERVER_NOTIFY_DELAY_MS = 1000ms
   ```

### 问题4：图片数据发送但节点不响应

**原因1**：节点没有初始化图片接收模块（已修复）
```c
// 修复前：只有 MESH_ROLE_EPD_NODE || MESH_NODE_ADDR==0x0003 才初始化
// 修复后：所有非网关节点都初始化
#if !(MESH_ROLE_GATEWAY || (MESH_NODE_ADDR == 0x0001))
    image_receiver_init();
#endif
```

**原因2**：数据包在传输层被丢弃
- 检查 `mesh_transport_send_by_conn_id()` 返回值
- 检查 `mesh_forward_send_broadcast()` 是否成功

## 调试命令

### 网关端查看状态

```c
// 添加调试打印到 mesh_main.c
osal_printk("%s DEBUG: neighbor_count=%d, server=%d, client=%d\r\n",
    MESH_LOG_TAG,
    mesh_transport_get_neighbor_count(),
    mesh_transport_get_server_conn_count(),
    mesh_transport_get_client_conn_count());
```

### 启用详细日志

```c
// mesh_config.h
// 关闭日志抑制
g_mesh_log_suppress = false;  // 设置为false显示所有日志
```

## 诊断流程图

```
1. 网关启动
   ↓
2. SLE Server初始化 (sle_uart_server_init)
   ↓
3. SLE Client初始化 (sle_uart_client_init)
   ↓
4. 启动SLE广播 (sle_start_announce)
   ↓
5. 节点扫描到网关
   ↓
6. 节点发起连接 (sle_uart_start_scan → 发现 → 连接)
   ↓
7. 连接建立 (mesh_transport_on_connect)
   ↓
8. 交换HELLO报文 (mesh_forward_send_hello)
   ↓
9. 学习Mesh地址 (mesh_addr_discovery)
   ↓
10. 连接进入ACTIVE状态 (CONN_ACTIVE)
    ↓
11. neighbor_count++
    ↓
12. 网关可以发送数据
```

## 验证修复

### 测试1：检查连接建立

1. 烧录固件后重启网关和节点
2. 等待10-15秒让连接建立
3. 在网关串口输入测试命令（如果支持）或查看日志
4. 期望看到：`broadcast to 1 neighbors` 或更多

### 测试2：发送测试图片

1. 从手机App发送小图片（例如100x100像素）
2. 观察网关日志：
   ```
   [ble gw] FC START: seq=0 total=250 ...
   [sle mesh] broadcast to 1 neighbors
   ```
3. 观察节点日志：
   ```
   [img rx] START: 100x100 total=5000B
   [img rx] DATA: seq=0 rx=1/250
   ...
   ```

### 测试3：完整图片传输

1. 发送实际尺寸图片（400x600 或 800x480）
2. 等待传输完成
3. 节点应显示图片
4. 查看最终日志：
   ```
   [img rx] DONE: 400x600 120000B → buffer ready
   [epaper] refresh triggered
   ```

## 可能需要的额外修复

如果连接仍然无法建立，可能需要检查：

1. **编译配置**：
   - Kconfig是否正确选择了GATEWAY/EPD_4IN/EPD_7IN3角色
   - `CONFIG_SAMPLE_SUPPORT_SLE_MESH` 是否定义

2. **硬件配置**：
   - SLE天线是否正常
   - UART引脚是否正确 (TXD=41, RXD=42)

3. **固件版本**：
   - 确保网关和节点使用兼容的固件版本
   - 检查 `MESH_FRAME_VERSION` 是否一致

4. **地址冲突**：
   - 确保每个设备的Mesh地址唯一
   - 不要有两个设备使用相同地址

---

**下一步**：如果连接建立成功但图片传输仍失败，请提供完整的串口日志进行深入分析。
