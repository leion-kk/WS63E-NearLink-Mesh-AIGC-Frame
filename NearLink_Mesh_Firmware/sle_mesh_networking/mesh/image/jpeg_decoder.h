/** JPEG 流式解码 + Floyd-Steinberg 6色抖动 → 直接输出到 ePaper SPI */
#ifndef JPEG_DECODER_H
#define JPEG_DECODER_H

#if defined(CONFIG_MAX_MESH_EPD_PANEL_4IN)
#define JPEG_SCRATCH_SIZE  28096U  /* 4" 400×600: 4096 + 400*16*3 + 2*(400*3*2) */
#else
#define JPEG_SCRATCH_SIZE  52096U  /* 7.3" 800×480: 4096 + 800*16*3 + 2*(800*3*2) */
#endif

#include <stdint.h>
#include <stdbool.h>

#ifdef __cplusplus
extern "C" {
#endif

/** 流式 JPEG 解码 + 抖动 → 直接写入 ePaper SPI */
bool jpeg_decode_stream_epd(const uint8_t *jpeg_data, uint32_t jpeg_size,
                             uint8_t *scratch, uint32_t scratch_size);

#ifdef __cplusplus
}
#endif

#endif /* JPEG_DECODER_H */
