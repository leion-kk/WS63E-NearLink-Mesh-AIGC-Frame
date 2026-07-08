#ifndef MESH_PANEL_H
#define MESH_PANEL_H

#include <stdint.h>

/** 墨水屏型号（烧录时确定，经 TOPO/HELLO 上报） */
#define MESH_PANEL_NONE      0
#define MESH_PANEL_4IN0E     1   /**< 400×600 Waveshare 4in0e */
#define MESH_PANEL_7IN3E     2   /**< 800×480 Waveshare 7.3in E6 */

/** 节点角色 */
#define MESH_NODE_ROLE_NONE     0
#define MESH_NODE_ROLE_GATEWAY  1
#define MESH_NODE_ROLE_RELAY    2
#define MESH_NODE_ROLE_EPD      3

uint8_t mesh_panel_get_role(void);
uint8_t mesh_panel_get_panel_id(void);
const char *mesh_panel_name(uint8_t panel_id);

#endif
