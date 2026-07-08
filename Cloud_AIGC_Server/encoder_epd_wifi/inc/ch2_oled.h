#ifndef CH2_OLED_H
#define CH2_OLED_H

#include <stdint.h>
#include "errcode.h"

#ifdef __cplusplus
extern "C" {
#endif

/*
 * 3.12" SSD1322 OLED + 字库芯片
 * 引脚配置适配 encoder_epd 项目
 */

/* OLED 引脚 */
#define CH2_OLED_PIN_SCL     12u
#define CH2_OLED_PIN_SDA      9u
#define CH2_OLED_PIN_CS      10u
#define CH2_OLED_PIN_DC      11u
#define CH2_OLED_PIN_RST     14u
#define CH2_OLED_PIN_FCS      6u
#define CH2_OLED_PIN_SOUT    13u

#define CH2_OLED_PIN_MODE_GPIO 0u
#define CH2_OLED_CLK_HALF_US  1u

#define CH2_OLED_WIDTH        256u
#define CH2_OLED_HEIGHT        64u
#define CH2_OLED_COL_OFFSET   0x1Cu

typedef enum {
    CH2_OLED_SONG_STYLE12 = 0,
    CH2_OLED_SONG_STYLE14,
    CH2_OLED_SONG_STYLE16,
    CH2_OLED_SONG_STYLE18,
    CH2_OLED_SONG_STYLE20,
    CH2_OLED_SONG_STYLE22,
    CH2_OLED_SONG_STYLE24,
    CH2_OLED_SONG_STYLE26
} ch2_oled_font_t;

typedef enum {
    CH2_OLED_NORMAL = 0,
    CH2_OLED_REVERSE = 1
} ch2_oled_dis_t;

errcode_t ch2_oled_init(void);
errcode_t ch2_oled_fill_gray(uint8_t gray_4bit);
errcode_t ch2_oled_draw_test_pattern(void);
errcode_t ch2_oled_flash_read_jedec_id(uint8_t *mid, uint8_t *mem_type, uint8_t *capacity);
void ch2_oled_set_font_style(ch2_oled_font_t font, ch2_oled_dis_t dis);
errcode_t ch2_oled_draw_gb2312(uint16_t x, uint16_t y, const uint8_t *gb2312);
void ch2_oled_draw_progress_bar(uint8_t percent);
void ch2_oled_tuning_demo(void);
void ch2_oled_force_start(void);

#ifdef __cplusplus
}
#endif

#endif /* CH2_OLED_H */
