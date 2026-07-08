#ifndef EPAPER_STUB_H
#define EPAPER_STUB_H

#include <stdbool.h>
#include <stdint.h>

static inline void epaper_trigger_mesh_image(const uint8_t *buf, uint32_t buf_size,
                                             uint16_t width, uint16_t height,
                                             uint8_t mode, uint32_t data_size)
{
    (void)buf;
    (void)buf_size;
    (void)width;
    (void)height;
    (void)mode;
    (void)data_size;
}

static inline bool epaper_is_busy(void)
{
    return false;
}

#endif /* EPAPER_STUB_H */
