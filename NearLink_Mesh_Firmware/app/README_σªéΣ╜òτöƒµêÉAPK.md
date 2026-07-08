# MeshGateway App — 4 寸墨水屏版

配套固件：`application/AIoTComm/test/sle_mesh_networking`

## 分辨率

- 默认：**400×600**（4 寸 EPD_4IN0e 竖屏）
- 可选：600×400（横屏，固件端旋转）

## 生成 APK

```bash
cd app && ./build_apk.sh
```

或在 Android Studio 中打开 `MeshGatewayApp` 工程 Build APK。

## 与固件配套

IMG_START 为 **16 字节**（TOTAL 32-bit）。App 内 `MeshProtocol.EPD_PANEL_WIDTH/HEIGHT` 必须与固件 `epaper.h` 一致。
