# MAX — NearLink-Mesh-ePaper 对齐版（4″ + 7.3″）

本目录 `application/AIoTComm/max_f/max` 的固件源码已与开源项目 [NearLink-Mesh-ePaper](https://github.com/NearLink-ePaper/NearLink-Mesh-ePaper) **完全对齐**。

**唯一差异**：支持两种墨水屏型号（烧录时固定）：

| 角色 | Mesh 地址 | 墨水屏 | 固件 |
|------|-----------|--------|------|
| Gateway | 0x0001 | 7.3″ 800×480（参考仓库 `epaper/`） | `output/ws63-liteos-app_max_gateway.fwpkg` |
| Relay | 0x0002 | 无屏 | `./build_firmware.sh RELAY` |
| EPD 4″ | 0x0003 | 4″ 400×600（`epaper_4in/`） | `output/ws63-liteos-app_max_epd_node_4in.fwpkg` |
| EPD 7.3″ | 0x0004 | 7.3″ 800×480（`epaper_7in3/` = 参考版） | `output/ws63-liteos-app_max_epd_7in3.fwpkg` |

## 构建

```bash
./build_firmware.sh GATEWAY
./build_firmware.sh EPD_NODE_4IN   # 或 EPD_4IN（兼容旧参数）
./build_firmware.sh EPD_7IN3
./build_firmware.sh RELAY
```

menuconfig：`AIoTComm → MAX unified mesh (AIoTComm/max_f/max)`

## PC 客户端（MeshMaxDesktop）

源码：`pc/MeshMaxDesktop/`（已同步到 `D:\MeshMaxDesktop`）

```powershell
cd D:\MeshMaxDesktop
npm install
npm run dist:win
```

功能：BLE 连接网关、拓扑查询、4″/7.3″ 六色发图、InkTime AI。详见 `pc/MeshMaxDesktop/README.md`。

## 源码结构

- `sle_mesh_networking/mesh/` — 与参考仓库一致的 Mesh 协议栈
- `sle_mesh_networking/epaper_7in3/` — 参考仓库 `epaper/` 原样复制
- `sle_mesh_networking/epaper_4in/` — 4 寸屏驱动（本项目扩展）

详细技术文档见 `README_NEARLINK.md`（来自参考仓库）。
