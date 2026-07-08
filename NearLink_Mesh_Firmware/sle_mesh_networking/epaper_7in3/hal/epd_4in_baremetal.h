#ifndef EPD_4IN_BAREMETAL_H
#define EPD_4IN_BAREMETAL_H

#include <stdint.h>

/* 面板物理分辨率（7.3寸 E6 全彩） */
#define EPD_WIDTH   800
#define EPD_HEIGHT  480

/* 4in0e 官方颜色索引（4bit 像素编码） */
#define EPD_COLOR_BLACK   0x00
#define EPD_COLOR_WHITE   0x01
#define EPD_COLOR_YELLOW  0x02
#define EPD_COLOR_RED     0x03
#define EPD_COLOR_BLUE    0x05
#define EPD_COLOR_GREEN   0x06

/* 核心控制函数 */
void EPD_4IN_Init(void);
void EPD_4IN_Display(const uint8_t *image_buffer);
void EPD_4IN_Refresh(void);

#endif /* EPD_4IN_BAREMETAL_H */