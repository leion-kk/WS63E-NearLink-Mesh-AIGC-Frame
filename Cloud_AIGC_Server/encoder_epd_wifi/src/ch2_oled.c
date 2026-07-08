#include "ch2_oled.h"

#include <stdbool.h>
#include <stddef.h>
#include "gpio.h"
#include "pinctrl.h"
#include "soc_osal.h"
#include "tcxo.h"

#define OLED_COLUMN_NUMBER CH2_OLED_WIDTH
#define OLED_LINE_NUMBER   CH2_OLED_HEIGHT

/* W25Qxx commands */
#define W25X_READ_DATA      0x03u
#define W25X_JEDEC_ID       0x9Fu

/* Font base addresses (same as reference code). */
#define CHAR6_12_ADD        0x1000u
#define CHAR7_14_ADD        0x1600u
#define CHAR8_16_ADD        0x1D00u
#define CHAR9_18_ADD        0x2500u
#define CHAR10_20_ADD       0x3700u
#define CHAR11_22_ADD       0x4B00u
#define CHAR12_24_ADD       0x6100u
#define CHAR13_26_ADD       0x7900u

#define CHINA12_12_ADD      0x9300u
#define CHINA14_14_ADD      0x39300u
#define CHINA16_16_ADD      0x71300u
#define CHINA18_18_ADD      0xB1300u
#define CHINA20_20_ADD      0x11D300u
#define CHINA22_22_ADD      0x195300u
#define CHINA24_24_ADD      0x219300u
#define CHINA26_26_ADD      0x2A9300u

typedef struct {
    uint8_t char_wide;
    uint8_t char_high;
    uint8_t word_wide;
    uint8_t word_high;
    uint16_t char_data_size;
    uint16_t word_data_size;
    ch2_oled_dis_t dis_mode;
    uint32_t base_word_add;
    uint32_t base_char_add;
} ch2_oled_font_mode_t;

static bool g_oled_ready = false;
static ch2_oled_font_mode_t g_font_mode = {0};

static void oled_delay_ms(uint32_t ms)
{
    (void)uapi_tcxo_delay_ms(ms);
}

static inline void oled_clk_0(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_SCL, 0); }
static inline void oled_clk_1(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_SCL, 1); }
static inline void oled_sda_0(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_SDA, 0); }
static inline void oled_sda_1(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_SDA, 1); }
static inline void oled_cs_0(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_CS, 0); }
static inline void oled_cs_1(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_CS, 1); }
static inline void oled_dc_0(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_DC, 0); }
static inline void oled_dc_1(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_DC, 1); }
static inline void oled_fcs_0(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_FCS, 0); }
static inline void oled_fcs_1(void) { uapi_gpio_set_val((pin_t)CH2_OLED_PIN_FCS, 1); }
static inline uint8_t oled_sout_get(void) { return (uint8_t)uapi_gpio_get_val((pin_t)CH2_OLED_PIN_SOUT); }

static void spi_send_byte(uint8_t byte)
{
    for (uint8_t i = 0; i < 8; i++) {
        oled_clk_0();
        if ((byte & 0x80u) == 0u) {
            oled_sda_0();
        } else {
            oled_sda_1();
        }
        byte <<= 1;
        oled_clk_1();
    }
    oled_clk_0();
}

static uint8_t spi_read_byte(void)
{
    uint8_t data = 0;
    for (uint8_t i = 0; i < 8; i++) {
        oled_clk_0();
        oled_sda_1(); /* release data line while reading from SOUT */
        data <<= 1;
        if (oled_sout_get() != 0u) {
            data |= 0x01u;
        }
        oled_clk_1();
    }
    oled_clk_0();
    return data;
}

static void oled_send_cmd(uint8_t cmd)
{
    oled_dc_0();
    oled_cs_0();
    spi_send_byte(cmd);
    oled_cs_1();
}

static void oled_send_data(uint8_t data)
{
    oled_dc_1();
    oled_cs_0();
    spi_send_byte(data);
    oled_cs_1();
}

static void row_set(uint8_t row_start, uint8_t row_end)
{
    oled_send_cmd(0x75u);
    oled_send_data(row_start);
    oled_send_data(row_end);
}

static void column_set(uint8_t col_start, uint8_t col_end)
{
    oled_send_cmd(0x15u);
    oled_send_data((uint8_t)(col_start + CH2_OLED_COL_OFFSET));
    oled_send_data((uint8_t)(col_end + CH2_OLED_COL_OFFSET));
}

static void add_set(uint16_t x_s, uint16_t y_s, uint16_t x_e, uint16_t y_e)
{
    column_set((uint8_t)(x_s / 4u), (uint8_t)(x_e / 4u));
    row_set((uint8_t)y_s, (uint8_t)y_e);
    oled_send_cmd(0x5Cu);
}

static void w25qxx_read(uint8_t *buffer, uint32_t addr, uint16_t bytes)
{
    if (buffer == NULL || bytes == 0u) {
        return;
    }

    /* 复位字库芯片状态：拉高再拉低，防止残留状态干扰 */
    oled_fcs_1();
    oled_fcs_0();
    spi_send_byte(W25X_READ_DATA);
    spi_send_byte((uint8_t)(addr >> 16));
    spi_send_byte((uint8_t)(addr >> 8));
    spi_send_byte((uint8_t)(addr));
    for (uint16_t i = 0; i < bytes; i++) {
        buffer[i] = spi_read_byte();
    }
    oled_fcs_1();
}

static errcode_t oled_gpio_init(void)
{
    errcode_t ret;
    ret = uapi_pin_set_mode((pin_t)CH2_OLED_PIN_SCL, (pin_mode_t)CH2_OLED_PIN_MODE_GPIO);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)CH2_OLED_PIN_SDA, (pin_mode_t)CH2_OLED_PIN_MODE_GPIO);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)CH2_OLED_PIN_RST, (pin_mode_t)CH2_OLED_PIN_MODE_GPIO);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)CH2_OLED_PIN_CS, (pin_mode_t)CH2_OLED_PIN_MODE_GPIO);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)CH2_OLED_PIN_DC, (pin_mode_t)CH2_OLED_PIN_MODE_GPIO);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)CH2_OLED_PIN_FCS, (pin_mode_t)CH2_OLED_PIN_MODE_GPIO);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_pin_set_mode((pin_t)CH2_OLED_PIN_SOUT, (pin_mode_t)CH2_OLED_PIN_MODE_GPIO);
    if (ret != ERRCODE_SUCC) return ret;

    ret = uapi_gpio_set_dir((pin_t)CH2_OLED_PIN_SCL, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)CH2_OLED_PIN_SDA, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)CH2_OLED_PIN_RST, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)CH2_OLED_PIN_CS, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)CH2_OLED_PIN_DC, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)CH2_OLED_PIN_FCS, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) return ret;
    ret = uapi_gpio_set_dir((pin_t)CH2_OLED_PIN_SOUT, GPIO_DIRECTION_INPUT);
    if (ret != ERRCODE_SUCC) return ret;

    oled_clk_0();
    oled_sda_0();
    oled_cs_1();
    oled_dc_1();
    oled_fcs_1();
    uapi_gpio_set_val((pin_t)CH2_OLED_PIN_RST, 1);
    return ERRCODE_SUCC;
}

static void oled_hw_reset(void)
{
    uapi_gpio_set_val((pin_t)CH2_OLED_PIN_RST, 0);
    oled_delay_ms(30);
    uapi_gpio_set_val((pin_t)CH2_OLED_PIN_RST, 1);
    oled_delay_ms(30);
}

static void set_font_style_internal(ch2_oled_font_t font, ch2_oled_dis_t dis)
{
    g_font_mode.dis_mode = dis;
    switch (font) {
        case CH2_OLED_SONG_STYLE12:
            g_font_mode.base_char_add = CHAR6_12_ADD;
            g_font_mode.base_word_add = CHINA12_12_ADD;
            g_font_mode.char_data_size = 1u * 12u;
            g_font_mode.char_high = 12u;
            g_font_mode.char_wide = 6u;
            g_font_mode.word_data_size = 2u * 12u;
            g_font_mode.word_high = 12u;
            g_font_mode.word_wide = 12u;
            break;
        case CH2_OLED_SONG_STYLE14:
            g_font_mode.base_char_add = CHAR7_14_ADD;
            g_font_mode.base_word_add = CHINA14_14_ADD;
            g_font_mode.char_data_size = 1u * 14u;
            g_font_mode.char_high = 14u;
            g_font_mode.char_wide = 7u;
            g_font_mode.word_data_size = 2u * 14u;
            g_font_mode.word_high = 14u;
            g_font_mode.word_wide = 14u;
            break;
        case CH2_OLED_SONG_STYLE16:
            g_font_mode.base_char_add = CHAR8_16_ADD;
            g_font_mode.base_word_add = CHINA16_16_ADD;
            g_font_mode.char_data_size = 1u * 16u;
            g_font_mode.char_high = 16u;
            g_font_mode.char_wide = 8u;
            g_font_mode.word_data_size = 2u * 16u;
            g_font_mode.word_high = 16u;
            g_font_mode.word_wide = 16u;
            break;
        case CH2_OLED_SONG_STYLE18:
            g_font_mode.base_char_add = CHAR9_18_ADD;
            g_font_mode.base_word_add = CHINA18_18_ADD;
            g_font_mode.char_data_size = 2u * 18u;
            g_font_mode.char_high = 18u;
            g_font_mode.char_wide = 9u;
            g_font_mode.word_data_size = 3u * 18u;
            g_font_mode.word_high = 18u;
            g_font_mode.word_wide = 18u;
            break;
        case CH2_OLED_SONG_STYLE20:
            g_font_mode.base_char_add = CHAR10_20_ADD;
            g_font_mode.base_word_add = CHINA20_20_ADD;
            g_font_mode.char_data_size = 2u * 20u;
            g_font_mode.char_high = 20u;
            g_font_mode.char_wide = 10u;
            g_font_mode.word_data_size = 3u * 20u;
            g_font_mode.word_high = 20u;
            g_font_mode.word_wide = 20u;
            break;
        case CH2_OLED_SONG_STYLE22:
            g_font_mode.base_char_add = CHAR11_22_ADD;
            g_font_mode.base_word_add = CHINA22_22_ADD;
            g_font_mode.char_data_size = 2u * 22u;
            g_font_mode.char_high = 22u;
            g_font_mode.char_wide = 11u;
            g_font_mode.word_data_size = 3u * 22u;
            g_font_mode.word_high = 22u;
            g_font_mode.word_wide = 22u;
            break;
        case CH2_OLED_SONG_STYLE24:
            g_font_mode.base_char_add = CHAR12_24_ADD;
            g_font_mode.base_word_add = CHINA24_24_ADD;
            g_font_mode.char_data_size = 2u * 24u;
            g_font_mode.char_high = 24u;
            g_font_mode.char_wide = 12u;
            g_font_mode.word_data_size = 3u * 24u;
            g_font_mode.word_high = 24u;
            g_font_mode.word_wide = 24u;
            break;
        case CH2_OLED_SONG_STYLE26:
        default:
            g_font_mode.base_char_add = CHAR13_26_ADD;
            g_font_mode.base_word_add = CHINA26_26_ADD;
            g_font_mode.char_data_size = 2u * 26u;
            g_font_mode.char_high = 26u;
            g_font_mode.char_wide = 13u;
            g_font_mode.word_data_size = 4u * 26u;
            g_font_mode.word_high = 26u;
            g_font_mode.word_wide = 26u;
            break;
    }
}

static errcode_t draw_gb2312_internal(uint16_t x_start, uint16_t y_start, const uint8_t *gb2312)
{
    uint8_t font_buf[128];
    uint8_t cache;
    uint8_t pix;
    uint32_t addr;
    uint16_t x_line;
    uint16_t add_x_start = x_start;
    uint16_t add_y_start = y_start;
    uint16_t add_x_end = 0u;
    uint16_t add_y_end = (uint16_t)(add_y_start + g_font_mode.word_high);
    const uint8_t *p = gb2312;

    if (!g_oled_ready || p == NULL) {
        return ERRCODE_INVALID_PARAM;
    }

    while (*p != '\0') {
        uint8_t msb = *p++;
        uint8_t lsb = *p++;
        for (uint16_t i = 0; i < sizeof(font_buf); i++) {
            font_buf[i] = 0u;
        }

        if (msb >= 0xA1u && lsb >= 0xA1u) {
            addr = (uint32_t)(msb - 0xA1u) * 94u + (uint32_t)(lsb - 0xA1u);
            addr = addr * g_font_mode.word_data_size + g_font_mode.base_word_add;
            w25qxx_read(font_buf, addr, g_font_mode.word_data_size);

            if ((add_x_start % 4u) != 0u) {
                add_x_start = (uint16_t)(add_x_start + (4u - (add_x_start % 4u)));
            }
            add_x_end = (uint16_t)(add_x_start + ((g_font_mode.word_data_size / g_font_mode.word_high) * 8u) - 1u);

            if (add_x_end > (OLED_COLUMN_NUMBER - 1u)) {
                add_y_start = (uint16_t)(add_y_start + g_font_mode.word_high);
                add_x_start = 0u;
                add_x_end = (uint16_t)(g_font_mode.word_wide - 1u);
                add_y_end = (uint16_t)(add_y_start + g_font_mode.word_high);
                if (add_y_end > OLED_LINE_NUMBER) {
                    add_y_start = 0u;
                }
            }

            x_line = (uint16_t)(g_font_mode.word_data_size / g_font_mode.word_high);
            add_set(add_x_start, add_y_start, add_x_end, add_y_end);
            for (uint16_t r = 0; r < g_font_mode.word_high; r++) {
                for (uint16_t c = 0; c < x_line; c++) {
                    cache = font_buf[c + x_line * r];
                    for (uint8_t z = 0; z < 4u; z++) {
                        pix = ((cache & 0x80u) != 0u) ? 0xF0u : 0x00u;
                        cache <<= 1;
                        if ((cache & 0x80u) != 0u) {
                            pix |= 0x0Fu;
                        }
                        if (g_font_mode.dis_mode == CH2_OLED_REVERSE) {
                            pix = (uint8_t)~pix;
                        }
                        oled_send_data(pix);
                        cache <<= 1;
                    }
                }
            }
            add_x_start = (uint16_t)(add_x_end + 1u);
            if ((add_x_start % 4u) != 0u) {
                add_x_start = (uint16_t)(add_x_start + (4u - (add_x_start % 4u)));
            }
            add_x_end = (uint16_t)(add_x_start + ((g_font_mode.word_data_size / g_font_mode.word_high) * 8u) - 1u);
        } else {
            addr = (uint32_t)msb * g_font_mode.char_data_size + g_font_mode.base_char_add;
            p--;
            if ((add_x_start % 4u) != 0u) {
                add_x_start = (uint16_t)(add_x_start + (4u - (add_x_start % 4u)));
            }
            add_x_end = (uint16_t)(add_x_start + ((g_font_mode.char_data_size / g_font_mode.char_high) * 8u) - 1u);
            w25qxx_read(font_buf, addr, g_font_mode.char_data_size);

            if (add_x_end > (OLED_COLUMN_NUMBER - 1u)) {
                add_y_start = (uint16_t)(add_y_start + g_font_mode.char_high);
                add_x_start = 0u;
                add_x_end = (uint16_t)(g_font_mode.char_wide - 1u);
                add_y_end = (uint16_t)(add_y_start + g_font_mode.char_high);
                if (add_y_end > OLED_LINE_NUMBER) {
                    add_y_start = 0u;
                }
            }

            x_line = (uint16_t)(g_font_mode.char_data_size / g_font_mode.char_high);
            add_set(add_x_start, add_y_start, add_x_end, add_y_end);
            for (uint16_t r = 0; r < g_font_mode.char_high; r++) {
                for (uint16_t c = 0; c < x_line; c++) {
                    cache = font_buf[c + x_line * r];
                    for (uint8_t z = 0; z < 4u; z++) {
                        pix = ((cache & 0x80u) != 0u) ? 0xF0u : 0x00u;
                        cache <<= 1;
                        if ((cache & 0x80u) != 0u) {
                            pix |= 0x0Fu;
                        }
                        if (g_font_mode.dis_mode == CH2_OLED_REVERSE) {
                            pix = (uint8_t)~pix;
                        }
                        oled_send_data(pix);
                        cache <<= 1;
                    }
                }
            }
            add_x_start = (uint16_t)(add_x_end + 1u);
            if ((add_x_start % 4u) != 0u) {
                add_x_start = (uint16_t)(add_x_start + (4u - (add_x_start % 4u)));
            }
            add_x_end = (uint16_t)(add_x_start + ((g_font_mode.char_data_size / g_font_mode.char_high) * 8u) - 1u);
        }
    }
    return ERRCODE_SUCC;
}

static void oled_show_picture(const uint8_t *buf, uint32_t len)
{
    if (buf == NULL || len < ((CH2_OLED_WIDTH * CH2_OLED_HEIGHT) / 2u)) {
        return;
    }
    add_set(0u, 0u, CH2_OLED_WIDTH - 1u, CH2_OLED_HEIGHT - 1u);
    for (uint32_t i = 0; i < ((CH2_OLED_WIDTH * CH2_OLED_HEIGHT) / 2u); i++) {
        oled_send_data(buf[i]);
    }
}

errcode_t ch2_oled_init(void)
{
    errcode_t ret;
    if (g_oled_ready) {
        return ERRCODE_SUCC;
    }

    ret = oled_gpio_init();
    if (ret != ERRCODE_SUCC) {
        osal_printk("[ch2_oled] gpio init failed: 0x%x\r\n", (unsigned)ret);
        return ret;
    }

    oled_hw_reset();

    oled_send_cmd(0xFDu);
    oled_send_data(0x12u);
    oled_send_cmd(0xAEu);
    oled_send_cmd(0xB3u);
    oled_send_data(0x91u);
    oled_send_cmd(0xCAu);
    oled_send_data(0x3Fu);
    oled_send_cmd(0xA2u);
    oled_send_data(0x00u);
    oled_send_cmd(0xA1u);
    oled_send_data(0x00u);
    oled_send_cmd(0xA0u);
    oled_send_data(0x14u);
    oled_send_data(0x11u);
    oled_send_cmd(0xABu);
    oled_send_data(0x01u);
    oled_send_cmd(0xB4u);
    oled_send_data(0xA0u);
    oled_send_data(0xFDu);
    oled_send_cmd(0xC1u);
    oled_send_data(0x9Fu);
    oled_send_cmd(0xC7u);
    oled_send_data(0x0Fu);
    oled_send_cmd(0xB1u);
    oled_send_data(0xE2u);
    oled_send_cmd(0xD1u);
    oled_send_data(0x82u);
    oled_send_data(0x20u);
    oled_send_cmd(0xBBu);
    oled_send_data(0x1Fu);
    oled_send_cmd(0xB6u);
    oled_send_data(0x08u);
    oled_send_cmd(0xBEu);
    oled_send_data(0x07u);
    oled_send_cmd(0xA6u);
    oled_send_cmd(0xAFu);

    set_font_style_internal(CH2_OLED_SONG_STYLE12, CH2_OLED_NORMAL);
    g_oled_ready = true;
    osal_printk("[ch2_oled] init ok\r\n");
    return ERRCODE_SUCC;
}

errcode_t ch2_oled_fill_gray(uint8_t gray_4bit)
{
    uint8_t pix = (uint8_t)(((gray_4bit & 0x0Fu) << 4) | (gray_4bit & 0x0Fu));
    if (!g_oled_ready) {
        return ERRCODE_FAIL;
    }
    add_set(0u, 0u, CH2_OLED_WIDTH - 1u, CH2_OLED_HEIGHT - 1u);
    for (uint32_t row = 0; row < CH2_OLED_HEIGHT; row++) {
        for (uint32_t col = 0; col < (CH2_OLED_WIDTH / 2u); col++) {
            oled_send_data(pix);
        }
    }
    return ERRCODE_SUCC;
}

errcode_t ch2_oled_draw_test_pattern(void)
{
    uint8_t pix;
    if (!g_oled_ready) {
        return ERRCODE_FAIL;
    }
    add_set(0u, 0u, CH2_OLED_WIDTH - 1u, CH2_OLED_HEIGHT - 1u);
    for (uint32_t y = 0; y < CH2_OLED_HEIGHT; y++) {
        for (uint32_t x = 0; x < (CH2_OLED_WIDTH / 2u); x++) {
            uint8_t p0 = (uint8_t)(((x + y) >> 1u) & 0x0Fu);
            uint8_t p1 = (uint8_t)((x + (y >> 1u)) & 0x0Fu);
            pix = (uint8_t)((p0 << 4) | p1);
            oled_send_data(pix);
        }
    }
    return ERRCODE_SUCC;
}

errcode_t ch2_oled_flash_read_jedec_id(uint8_t *mid, uint8_t *mem_type, uint8_t *capacity)
{
    if (!g_oled_ready || mid == NULL || mem_type == NULL || capacity == NULL) {
        return ERRCODE_INVALID_PARAM;
    }
    oled_cs_1();
    oled_fcs_0();
    spi_send_byte(W25X_JEDEC_ID);
    *mid = spi_read_byte();
    *mem_type = spi_read_byte();
    *capacity = spi_read_byte();
    oled_fcs_1();
    return ERRCODE_SUCC;
}

void ch2_oled_set_font_style(ch2_oled_font_t font, ch2_oled_dis_t dis)
{
    set_font_style_internal(font, dis);
}

errcode_t ch2_oled_draw_gb2312(uint16_t x, uint16_t y, const uint8_t *gb2312)
{
    return draw_gb2312_internal(x, y, gb2312);
}

void ch2_oled_tuning_demo(void)
{
    static const uint8_t text_gb2312[] = {
        0x47, 0x42, 0x32, 0x33, 0x31, 0x32, 0xD7, 0xD6, 0xBF, 0xE2, 0xB2, 0xE2, 0xCA, 0xD4, 0x00
    };

    if (!g_oled_ready) {
        return;
    }

    (void)ch2_oled_fill_gray(0x0u);
    (void)ch2_oled_draw_test_pattern();
    oled_delay_ms(600);
    (void)ch2_oled_fill_gray(0x0u);

    for (int i = (int)CH2_OLED_SONG_STYLE12; i <= (int)CH2_OLED_SONG_STYLE26; i++) {
        ch2_oled_set_font_style((ch2_oled_font_t)i, (i & 1) ? CH2_OLED_REVERSE : CH2_OLED_NORMAL);
        (void)ch2_oled_draw_gb2312(0u, 10u, text_gb2312);
        oled_delay_ms(700);
        (void)ch2_oled_fill_gray(0x0u);
    }

    /* Keep a small reference image capability for future use. */
    (void)oled_show_picture;
}

void ch2_oled_force_start(void)
{
    g_oled_ready = false;
    ch2_oled_init();
}

void ch2_oled_draw_progress_bar(uint8_t percent)
{
    /* 进度条区域：x=10~130 (120像素宽), y=30~40 (10像素高) */
    uint8_t x, y;
    uint8_t fill_end;

    if (percent > 100) percent = 100;
    fill_end = (uint8_t)((uint16_t)percent * 120 / 100);

    /* 设置绘制区域 */
    column_set(10, 130);
    row_set(30, 40);
    oled_send_cmd(0x5Cu);

    /* 逐像素绘制：左边填黑（已下载），右边留白（未下载） */
    for (y = 30; y <= 40; y++) {
        for (x = 10; x <= 130; x++) {
            if ((x - 10) < fill_end) {
                oled_send_data(0xF0u);  /* 黑色（已下载） */
            } else {
                oled_send_data(0x00u);  /* 白色（未下载） */
            }
        }
    }
}

