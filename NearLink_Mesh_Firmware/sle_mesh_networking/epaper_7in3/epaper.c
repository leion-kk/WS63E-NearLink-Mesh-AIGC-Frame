/*
 * 7.3" E6 e-Paper — 薄封装，刷屏路径与 ch2/epd111_test 一致：
 *   EPD_4IN_Init() → 延时 → EPD_4IN_Display() / EPD_4IN_Refresh()
 *
 * EPD_SendCommand/Data 仅供 jpeg_decoder 流式写 RAM(0x10) 使用。
 */
#include "epaper.h"
#include "ws63_hal_port.h"
#include "epd_4in_baremetal.h"
#include "osal_debug.h"
#include "soc_osal.h"
#include "watchdog.h"

unsigned char EPD_Flag = 0;

static bool g_epd_hw_ready = false;

/** 批量写 RAM，避免逐字节 CS 翻转（480×800 旋转路径约 192000B） */
static void epd_send_data_buffer(const uint8_t *buf, uint32_t len)
{
    uint32_t i;

    if (!g_epd_hw_ready || buf == NULL || len == 0) {
        return;
    }
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(1);
    for (i = 0; i < len; i++) {
        WS63_SPI_WriteByte(buf[i]);
#if EPD_TX_THROTTLE_EVERY_BYTES > 0
        if ((i % EPD_TX_THROTTLE_EVERY_BYTES) == 0 && i > 0) {
            WS63_Delay_ms(EPD_TX_THROTTLE_DELAY_MS);
        }
#endif
        if ((i & 0x3FFU) == 0) {
            uapi_watchdog_kick();
            osal_yield();
        }
    }
    WS63_SPI_End();
}

void EPD_SendCommand(uint8_t Reg)
{
    if (!g_epd_hw_ready) {
        return;
    }
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(0);
    WS63_SPI_WriteByte(Reg);
    WS63_SPI_End();
}

void EPD_SendData(uint8_t Data)
{
    if (!g_epd_hw_ready) {
        return;
    }
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(1);
    WS63_SPI_WriteByte(Data);
    WS63_SPI_End();
}

void EPD_refresh(void)
{
    EPD_4IN_Refresh();
}

void EPD_Reset(void)
{
    WS63_GPIO_SetRST(1);
    WS63_Delay_ms(EPD_RST_HIGH_PRE_MS);
    WS63_GPIO_SetRST(0);
    WS63_Delay_ms(EPD_RST_LOW_MS);
    WS63_GPIO_SetRST(1);
    WS63_Delay_ms(EPD_RST_HIGH_POST_MS);
}

void EPD_lut_GC(void) {}
void EPD_lut_DU(void) {}

void EPD_Init(void)
{
    /* 与 epd111_test main.c 第 1 步一致：仅 HW init + 100ms，面板 init 延至刷屏前 */
    if (!g_epd_hw_ready) {
        WS63_Hardware_Init();
        g_epd_hw_ready = WS63_Hardware_IsReady();
        if (g_epd_hw_ready) {
            WS63_Delay_ms(100);
            osal_printk("ePaper: HW init ok (bit-bang SPI)\r\n");
        } else {
            osal_printk("ePaper: HW init FAILED\r\n");
        }
    }
    EPD_Flag = 0;
}

void EPD_display(uint8_t *picData)
{
    if (!g_epd_hw_ready || picData == NULL) {
        return;
    }
    /* 与 epd111_test main.c 相同：init 后等待面板就绪再送 192000 字节 + 全局刷新 */
    EPD_4IN_Init();
    WS63_Delay_ms(1000);
    EPD_4IN_Display((const uint8_t *)picData);
}

void EPD_display_NUM(uint8_t color)
{
    uint32_t total = EPD_FRAME_4BPP_BYTES;
    uint32_t i;
    uint8_t nib = (uint8_t)((color & 0x0Fu) | ((color & 0x0Fu) << 4));

    if (!g_epd_hw_ready) {
        return;
    }
    EPD_4IN_Init();
    WS63_Delay_ms(200);
    EPD_SendCommand(0x10);
    for (i = 0; i < total; i++) {
        if ((i & 0x3FFU) == 0) {
            uapi_watchdog_kick();
        }
        EPD_SendData(nib);
    }
    EPD_4IN_Refresh();
}

void EPD_display_part(const uint8_t *picData, uint16_t xstart, uint16_t ystart,
                      uint16_t image_width, uint16_t image_height)
{
    (void)xstart;
    (void)ystart;
    (void)image_width;
    (void)image_height;
    EPD_display((uint8_t *)(uintptr_t)picData);
}

void EPD_Show7Block(void)
{
    uint8_t palette[] = { EPD_BLACK, EPD_WHITE, EPD_YELLOW, EPD_RED, EPD_BLUE, EPD_GREEN };
    uint32_t bytes_per_row = (uint32_t)EPD_WIDTH / 2u;
    uint32_t rows_per_stripe = (uint32_t)EPD_HEIGHT / 6u;
    uint8_t line[512];
    uint8_t s;

    if (!g_epd_hw_ready) {
        return;
    }
    EPD_4IN_Init();
    WS63_Delay_ms(1000);
    EPD_SendCommand(0x10);
    for (s = 0; s < 6u; s++) {
        uint8_t byte_data = (uint8_t)((palette[s] << 4) | palette[s]);
        uint32_t row, col;
        for (row = 0; row < rows_per_stripe; row++) {
            for (col = 0; col < bytes_per_row; col++) {
                line[col] = byte_data;
            }
            for (col = 0; col < bytes_per_row; col++) {
                EPD_SendData(line[col]);
            }
            uapi_watchdog_kick();
        }
    }
    EPD_4IN_Refresh();
}

void EPD_Clear(void)
{
    EPD_display_NUM(EPD_WHITE);
}

/** 竖屏 RAW：按行旋转 + 批量 SPI（栈上 400B 行缓冲） */
void EPD_display_1bpp(const uint8_t *buf, uint16_t width, uint16_t height)
{
    uint32_t erow;
    uint16_t bpr = (uint16_t)((width + 7u) / 8u);
    uint8_t line[EPD_WIDTH / 2u];

    if (!g_epd_hw_ready) {
        return;
    }
    osal_printk("ePaper: 1bpp rotate %ux%u → %ux%u\r\n",
                width, height, EPD_WIDTH, EPD_HEIGHT);
    EPD_4IN_Init();
    WS63_Delay_ms(1000);
    EPD_SendCommand(0x10);
    for (erow = 0; erow < EPD_HEIGHT; erow++) {
        uint32_t ecol;
        for (ecol = 0; ecol < EPD_WIDTH / 2u; ecol++) {
            uint32_t lx = ecol * 2u;
            uint32_t rx = ecol * 2u + 1u;
            uint8_t left, right;
            if (lx < height && erow < width) {
                uint32_t sr = height - 1u - lx;
                left = (buf[sr * bpr + erow / 8u] >> (7u - (erow & 7u))) & 1u
                    ? EPD_BLACK : EPD_WHITE;
            } else {
                left = EPD_WHITE;
            }
            if (rx < height && erow < width) {
                uint32_t sr = height - 1u - rx;
                right = (buf[sr * bpr + erow / 8u] >> (7u - (erow & 7u))) & 1u
                    ? EPD_BLACK : EPD_WHITE;
            } else {
                right = EPD_WHITE;
            }
            line[ecol] = (uint8_t)((left << 4) | right);
        }
        epd_send_data_buffer(line, EPD_WIDTH / 2u);
        if ((erow & 0x3Fu) == 0) {
            osal_printk("ePaper: 1bpp row %lu/%u\r\n",
                        (unsigned long)erow, EPD_HEIGHT);
        }
    }
    osal_printk("ePaper: 1bpp TX done, refreshing...\r\n");
    EPD_4IN_Refresh();
}

void EPD_display_4bpp(const uint8_t *buf, uint16_t width, uint16_t height)
{
    uint32_t erow;
    uint8_t line[EPD_WIDTH / 2u];

    if (!g_epd_hw_ready) {
        return;
    }
    osal_printk("ePaper: 4bpp rotate %ux%u → %ux%u\r\n",
                width, height, EPD_WIDTH, EPD_HEIGHT);
    EPD_4IN_Init();
    WS63_Delay_ms(1000);
    EPD_SendCommand(0x10);
    for (erow = 0; erow < EPD_HEIGHT; erow++) {
        uint32_t ecol;
        for (ecol = 0; ecol < EPD_WIDTH / 2u; ecol++) {
            uint32_t lx = ecol * 2u;
            uint32_t rx = ecol * 2u + 1u;
            uint8_t left, right;
            if (lx < height && erow < width) {
                uint32_t sr = height - 1u - lx;
                uint32_t sc = erow;
                uint8_t byte = buf[sr * (width / 2u) + sc / 2u];
                left = (sc & 1u) ? (byte & 0x0Fu) : (byte >> 4);
            } else {
                left = EPD_WHITE;
            }
            if (rx < height && erow < width) {
                uint32_t sr = height - 1u - rx;
                uint32_t sc = erow;
                uint8_t byte = buf[sr * (width / 2u) + sc / 2u];
                right = (sc & 1u) ? (byte & 0x0Fu) : (byte >> 4);
            } else {
                right = EPD_WHITE;
            }
            line[ecol] = (uint8_t)((left << 4) | right);
        }
        epd_send_data_buffer(line, EPD_WIDTH / 2u);
        if ((erow & 0x3Fu) == 0) {
            osal_printk("ePaper: 4bpp row %lu/%u\r\n",
                        (unsigned long)erow, EPD_HEIGHT);
        }
    }
    osal_printk("ePaper: 4bpp TX done, refreshing...\r\n");
    EPD_4IN_Refresh();
}

void EPD_sleep(void)
{
    if (!g_epd_hw_ready) {
        return;
    }
    EPD_SendCommand(0x07);
    EPD_SendData(0xA5);
    WS63_Delay_ms(200);
}
