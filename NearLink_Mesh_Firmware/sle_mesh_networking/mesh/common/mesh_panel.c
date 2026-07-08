#include "mesh_panel.h"

uint8_t mesh_panel_get_role(void)
{
#if defined(MESH_ROLE_GATEWAY) && (MESH_ROLE_GATEWAY != 0)
    return MESH_NODE_ROLE_GATEWAY;
#elif defined(MESH_ROLE_RELAY) && (MESH_ROLE_RELAY != 0)
    return MESH_NODE_ROLE_RELAY;
#elif defined(MESH_ROLE_EPD_NODE) && (MESH_ROLE_EPD_NODE != 0)
    return MESH_NODE_ROLE_EPD;
#else
    return MESH_NODE_ROLE_NONE;
#endif
}

uint8_t mesh_panel_get_panel_id(void)
{
#if defined(MESH_ROLE_GATEWAY) && (MESH_ROLE_GATEWAY != 0)
#if defined(CONFIG_MAX_MESH_EPD_PANEL_4IN)
    return MESH_PANEL_4IN0E;
#elif defined(CONFIG_MAX_MESH_EPD_PANEL_7IN3)
    return MESH_PANEL_7IN3E;
#else
    return MESH_PANEL_NONE;
#endif
#elif defined(MESH_ROLE_EPD_NODE) && (MESH_ROLE_EPD_NODE != 0)
#if defined(CONFIG_MAX_MESH_EPD_PANEL_7IN3)
    return MESH_PANEL_7IN3E;
#else
    return MESH_PANEL_4IN0E;
#endif
#else
    return MESH_PANEL_NONE;
#endif
}

const char *mesh_panel_name(uint8_t panel_id)
{
    switch (panel_id) {
    case MESH_PANEL_4IN0E: return "4in0e 400x600";
    case MESH_PANEL_7IN3E: return "7in3e 800x480";
    default: return "none";
    }
}
