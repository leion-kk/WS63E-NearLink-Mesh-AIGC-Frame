# MAX SLE Mesh 固件编译说明

## 📦 固件角色说明

本项目需要为不同角色编译专用固件：

### 1. 网关固件 (GATEWAY)
- **Mesh地址**：0x0001
- **功能**：
  - 通过BLE接收手机App发送的图片数据
  - 通过SLE Mesh转发图片到各个节点
  - 板载7.3寸墨水屏（可选）
- **固件文件**：`ws63-liteos-app_max_gateway.fwpkg`

### 2. 4寸屏节点固件 (EPD_4IN)
- **Mesh地址**：0x0003
- **屏幕尺寸**：4英寸 400×600 像素
- **功能**：
  - 通过SLE Mesh接收网关发送的图片数据
  - 在4寸墨水屏上显示图片
- **固件文件**：`ws63-liteos-app_max_epd_4in.fwpkg`

### 3. 7.3寸屏节点固件 (EPD_7IN3)
- **Mesh地址**：0x0004
- **屏幕尺寸**：7.3英寸 800×480 像素
- **功能**：
  - 通过SLE Mesh接收网关发送的图片数据
  - 在7.3寸墨水屏上显示图片
- **固件文件**：`ws63-liteos-app_max_epd_7in3.fwpkg`

---

## 🔧 编译命令

```bash
cd /home/a123/ws63/fbb_ws63/src/application/AIoTComm/max_f/max

# 编译网关固件
./build_firmware.sh GATEWAY

# 编译4寸屏节点固件
./build_firmware.sh EPD_4IN

# 编译7.3寸屏节点固件
./build_firmware.sh EPD_7IN3

# 或一次性编译所有
./build_all.sh
```

---

## 📂 固件输出位置

编译成功后，固件包位于：

```
/home/a123/ws63/fbb_ws63/src/application/AIoTComm/max_f/max/output/
├── ws63-liteos-app_max_gateway.fwpkg    # 网关固件
├── ws63-liteos-app_max_epd_4in.fwpkg    # 4寸屏节点固件
├── ws63-liteos-app_max_epd_7in3.fwpkg   # 7.3寸屏节点固件
└── MeshGatewayApp-debug.apk             # 手机App
```

---

## 🎯 烧录指南

### 网关设备
1. 使用烧录工具打开 `ws63-liteos-app_max_gateway.fwpkg`
2. 连接网关设备
3. 烧录固件
4. 重启设备

### 4寸屏节点
1. 使用烧录工具打开 `ws63-liteos-app_max_epd_4in.fwpkg`
2. 连接4寸屏设备
3. 烧录固件
4. 重启设备

### 7.3寸屏节点
1. 使用烧录工具打开 `ws63-liteos-app_max_epd_7in3.fwpkg`
2. 连接7.3寸屏设备
3. 烧录固件
4. 重启设备

---

## ⚠️ 重要提示

1. **不要混淆固件**：每个角色必须烧录对应的固件包
2. **地址匹配**：确保每个设备的Mesh地址与角色一致
3. **完整烧录**：所有设备都需要烧录修复后的新固件
4. **测试顺序**：先启动网关，再启动节点，等待10-15秒建立连接

---

## 🧪 验证方法

### 检查网关日志
```
[sle mesh] ===== Mesh node 0x0001 ACTIVE =====
[sle mesh] broadcast to 1 neighbors  ← 应该显示 > 0
```

### 检查节点日志
```
[sle mesh] ===== Mesh node 0x0003 ACTIVE =====
[img rx] image_receiver_init OK
[img rx] START: 400x600 total=120000B
```

### 发送测试图片
从手机App发送图片，观察节点是否能正常接收和显示。

---

**编译状态**：正在进行中...  
**预计完成时间**：5-10分钟
