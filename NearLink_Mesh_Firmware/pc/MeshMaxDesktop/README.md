# Mesh MAX Gateway — PC 客户端

基于 [shadcn/ui](https://github.com/shadcn-ui/ui) 的 Windows 桌面网关控制台，功能对齐 Android MeshGatewayApp，并新增 **网关状态监控** 面板。

## 功能

| 功能 | 说明 |
|------|------|
| BLE 扫描/连接 | SLE_GW_* 网关 |
| 拓扑查询 | 自动 30s 刷新 + 屏型 AA 8E |
| 单播文本 | 向节点发送 UTF-8 |
| 单播图片 | 裁剪 → EPD 预览 → 快速/ACK 模式 |
| 组播图片 | 多选最多 8 节点 |
| 色条测试 | 400×600 六色竖条 |
| **网关监控** | BLE 链路、拓扑统计、传图进度、事件时间线 |
| 通信日志 | 上下行消息 |

## 构建 EXE（Windows）

```powershell
cd D:\MeshMaxDesktop
npm install
npm run rebuild:native   # 重建 noble/sharp 原生模块
npm run dist:win         # → release\win-unpacked\Mesh MAX Gateway.exe
npm run dist:win:setup   # → NSIS 安装包
```

> WSL 内无法使用 BLE，请在 **Windows PowerShell** 中构建和运行。

## 开发

```powershell
npm run dev
```

## 协议

与固件 / Android App 一致：GATT FFE0/FFE1/FFE2，Mesh 协议 AA 帧。
