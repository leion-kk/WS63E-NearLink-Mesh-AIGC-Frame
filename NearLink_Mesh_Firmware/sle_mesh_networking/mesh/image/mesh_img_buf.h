/** 网关 BLE 缓存与 image_receiver 接收缓冲共用，避免双份 SRAM 占用 */
#ifndef MESH_IMG_BUF_H
#define MESH_IMG_BUF_H

#include <stdint.h>
#include "image_receiver.h"

#ifdef __cplusplus
extern "C" {
#endif

extern uint8_t g_mesh_img_buf[IMG_RX_BUF_SIZE];

static inline uint8_t *mesh_img_buf(void)
{
    return g_mesh_img_buf;
}

#ifdef __cplusplus
}
#endif

#endif /* MESH_IMG_BUF_H */
