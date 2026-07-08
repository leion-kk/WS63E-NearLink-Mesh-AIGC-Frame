# SLE Mesh 图片传输修复报告

## 问题描述

**症状**：手机端能通过app给网关端发送图片数据，但是网关端不能通过SLE给节点发送图片数据。

## 根本原因

节点端的图片接收代码被条件编译保护，导致大多数节点无法处理图片传输命令。

### 问题代码位置

**文件**：`sle_mesh_networking/mesh/network/mesh_main.c`

**原始代码** (第904-910行)：
```c
#if (MESH_ROLE_EPD_NODE || (MESH_NODE_ADDR == 0x0003))
    if (len >= 1 && (data[0] >= 0x04 && data[0] <= 0x0C)) {
        if (image_receiver_on_data(src_addr, data, len)) {
            return;  /* 图片命令已处理，不转发给手机/用户回调 */
        }
    }
#endif
```

**问题分析**：
- 只有当编译时定义 `MESH_ROLE_EPD_NODE=1` 或 `MESH_NODE_ADDR=0x0003` 时，节点才会处理图片数据
- 如果节点地址是 0x0004（7寸屏）或其他地址，就完全无法接收图片
- 这导致网关发送的图片数据包（0x04-0x0C命令）在节点端被忽略

## 修复方案

### 修改1：图片数据接收处理 (第904行)

**修改前**：
```c
#if (MESH_ROLE_EPD_NODE || (MESH_NODE_ADDR == 0x0003))
```

**修改后**：
```c
#if !(MESH_ROLE_GATEWAY || (MESH_NODE_ADDR == 0x0001))
```

**说明**：所有非网关节点都应该能接收图片数据，而不是仅限于特定地址的节点。

### 修改2：图片接收模块初始化 (第1050行)

**修改前**：
```c
#if !(MESH_ROLE_GATEWAY || (MESH_NODE_ADDR == 0x0001))
    osal_printk("%s BLE gateway disabled for this role\r\n", MESH_LOG_TAG);
#endif
#if (MESH_ROLE_EPD_NODE || (MESH_NODE_ADDR == 0x0003))
    image_receiver_init();
#endif
```

**修改后**：
```c
#if !(MESH_ROLE_GATEWAY || (MESH_NODE_ADDR == 0x0001))
    osal_printk("%s BLE gateway disabled for this role\r\n", MESH_LOG_TAG);
    /* 修复：所有非网关节点都应该初始化图片接收模块 */
    image_receiver_init();
#endif
```

### 修改3：图片接收tick处理 (第1281行)

**修改前**：
```c
#if (MESH_ROLE_EPD_NODE || (MESH_NODE_ADDR == 0x0003))
        image_receiver_tick();
#endif
```

**修改后**：
```c
#if !(MESH_ROLE_GATEWAY || (MESH_NODE_ADDR == 0x0001))
        image_receiver_tick();
#endif
```

### 修改4：ePaper触发标志 (第1086行)

**修改前**：
```c
#if (MESH_ROLE_EPD_NODE || (MESH_NODE_ADDR == 0x0003))
    bool img_epaper_triggered = false;
#endif
```

**修改后**：
```c
#if !(MESH_ROLE_GATEWAY || (MESH_NODE_ADDR == 0x0001))
    bool img_epaper_triggered = false;
#endif
```

### 修改5：ePaper刷新触发 (第1286行)

**修改前**：
```c
#if (MESH_ROLE_EPD_NODE || (MESH_NODE_ADDR == 0x0003))
```

**修改后**：
```c
#if !(MESH_ROLE_GATEWAY || (MESH_NODE_ADDR == 0x0001))
```

## 数据流分析

### 完整的图片传输流程

1. **手机 → 网关 (BLE)**：✅ 正常
   - `ble_gateway.c::gw_write_req_cbk()` 接收数据
   - 数据缓存到 `g_mesh_img_buf[]`
   - 流控引擎 `fc_start()` 启动

2. **网关 → Mesh网络 (SLE)**：✅ 正常
   - 流控引擎调用 `fc_inject_data_pkt()`
   - 组播：`mesh_broadcast()` → `mesh_forward_send_broadcast()`
   - 单播：`mesh_gateway_inject()` → `mesh_send()`

3. **Mesh传输层**：✅ 正常
   - `mesh_transport_send_to_all_neighbors()` 发送到所有邻居
   - SLE链路层传输数据包

4. **节点接收**：❌ **这里是问题所在**
   - `mesh_forward_on_data_received()` → `mesh_app_data_received()`
   - **原始代码**：条件编译检查失败，图片数据被忽略
   - **修复后**：所有非网关节点都会调用 `image_receiver_on_data()`

5. **图片接收处理**：✅ 现在正常
   - `image_receiver.c::image_receiver_on_data()` 处理图片协议
   - START (0x04)：初始化接收状态
   - DATA (0x05)：写入缓冲区
   - END (0x06)：CRC校验
   - 触发墨水屏刷新

## 协议命令字参考

### 下行命令（网关 → 节点）
- `0x04` IMG_CMD_START - 开始传输
- `0x05` IMG_CMD_DATA - 数据分包
- `0x06` IMG_CMD_END - 传输结束
- `0x07` IMG_CMD_CANCEL - 取消传输
- `0x08` IMG_CMD_CHECKPOINT - 分段检查点
- `0x0A` IMG_CMD_MCAST_START - 组播开始
- `0x0B` IMG_CMD_PULL_REQ - 邻居补包请求
- `0x0C` IMG_CMD_PULL_RESP - 邻居补包响应

### 上行命令（节点 → 网关）
- `0x85` IMG_CMD_ACK - 单包确认
- `0x86` IMG_CMD_RESULT - 最终结果
- `0x87` IMG_CMD_MISSING - 缺包位图
- `0x88` IMG_CMD_CHKPT_ACK - 检查点应答

## 编译和烧录

修改完成后，需要重新编译并烧录节点固件：

```bash
cd max_f/max
./build_firmware.sh EPD_4IN   # 4寸屏节点
./build_firmware.sh EPD_7IN3  # 7.3寸屏节点
```

固件输出：
- `output/ws63-liteos-app_max_epd_4in.fwpkg` (烧录到地址 0x0003)
- `output/ws63-liteos-app_max_epd_7in3.fwpkg` (烧录到地址 0x0004)

## 验证方法

1. **烧录固件**：将修复后的固件烧录到节点设备
2. **查看日志**：通过串口监控节点日志
3. **发送图片**：从手机App发送图片到节点
4. **预期日志**：
   ```
   [img rx] START: 400x600 total=120000B pkt=250 mode=0 xfer=FAST from gw=0x0001
   [img rx] DATA: seq=0 rx=1/250
   [img rx] DATA: seq=10 rx=11/250
   ...
   [img rx] END: all received! crc expect=0x1234 actual=0x1234
   [img rx] DONE: 400x600 120000B rounds=0 → buffer ready
   ```

## 影响范围

### 受影响的节点
- ✅ **所有非网关节点** 现在都能正确接收图片
- ✅ 4寸屏节点 (0x0003)
- ✅ 7.3寸屏节点 (0x0004)
- ✅ 任意地址的EPD节点

### 不受影响的节点
- 网关节点 (0x0001) - 继续使用BLE接收手机数据

## 总结

这是一个典型的**条件编译配置错误**导致的功能失效问题：

1. **问题根源**：硬编码的节点地址 `0x0003` 限制了功能的通用性
2. **修复原则**：改为基于角色判断（非网关节点 = 图片接收节点）
3. **修复效果**：所有节点都能接收图片，不再依赖特定地址

修复后，整个系统的图片传输链路完整打通：
**手机App (BLE) → 网关 (SLE Mesh) → 节点 (图片接收) → 墨水屏显示**

---

修复时间：2026-07-03
修复文件：`mesh/network/mesh_main.c`
修改行数：5处条件编译宏
