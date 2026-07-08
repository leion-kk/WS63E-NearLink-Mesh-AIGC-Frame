#ifndef EPD_H
#define EPD_H

#include <stddef.h>
#include <stdint.h>
#include <stdbool.h>

/* 7.3" Waveshare e-Paper (E) E6, landscape 800×480 (ch2/epd111_test) */
#define EPD_WIDTH  800
#define EPD_HEIGHT 480

#define EPD_FRAME_4BPP_BYTES  ((uint32_t)EPD_WIDTH * (uint32_t)EPD_HEIGHT / 2u)  /* 192000 */
#define EPD_FRAME_1BPP_BYTES  ((uint32_t)EPD_WIDTH * (uint32_t)EPD_HEIGHT / 8u)  /* 48000 */

/* 7.3" E6 4-bit pixel color index */
#define EPD_BLACK  0x0
#define EPD_WHITE  0x1
#define EPD_YELLOW 0x2
#define EPD_RED    0x3
#define EPD_BLUE   0x5
#define EPD_GREEN  0x6

extern unsigned char EPD_Flag;

void EPD_Reset(void);
void EPD_SendCommand(uint8_t Reg);
void EPD_SendData(uint8_t Data);
void EPD_refresh(void);
void EPD_lut_GC(void);
void EPD_lut_DU(void);
void EPD_Init(void);
void EPD_display(uint8_t *picData);
void EPD_display_NUM(uint8_t color);
void EPD_display_part(const uint8_t *picData, uint16_t xstart, uint16_t ystart,
                      uint16_t image_width, uint16_t image_height);
void EPD_Show7Block(void);
void EPD_Clear(void);
void EPD_sleep(void);
void EPD_display_1bpp(const uint8_t *buf, uint16_t width, uint16_t height);
void EPD_display_4bpp(const uint8_t *buf, uint16_t width, uint16_t height);

void epaper_trigger_mesh_image(const uint8_t *buf, uint32_t buf_size,
                               uint16_t width, uint16_t height,
                               uint8_t mode, uint32_t data_size);

/** 墨水屏任务正在刷屏（含 SPI 送数 + 全局刷新），期间勿覆盖图传缓冲 */
bool epaper_is_busy(void);

#endif
