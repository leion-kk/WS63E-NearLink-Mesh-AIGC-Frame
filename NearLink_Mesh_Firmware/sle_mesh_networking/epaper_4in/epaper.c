/*
 * 4" E e-Paper glue for SLE Mesh (WS63 + EPD_4IN0e).
 * HAL: epaper/hal/ws63_hal_port + epd_4in_baremetal
 */
#include "epaper.h"
#include "ws63_hal_port.h"
#include "epd_4in_baremetal.h"
#include "soc_osal.h"
#include "watchdog.h"

unsigned char EPD_Flag = 0;

static bool g_epd_hw_ready = false;

void EPD_SendCommand(uint8_t Reg)
{
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(0);
    WS63_SPI_WriteByte(Reg);
    WS63_SPI_End();
}

void EPD_SendData(uint8_t Data)
{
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
    if (!g_epd_hw_ready) {
        WS63_Hardware_Init();
        g_epd_hw_ready = WS63_Hardware_IsReady();
    }
    EPD_Flag = 0;
    if (g_epd_hw_ready) {
        EPD_4IN_Init();
    }
}

void EPD_display(uint8_t *picData)
{
    EPD_4IN_Display((const uint8_t *)picData);
}

void EPD_display_NUM(uint8_t color)
{
    uint32_t total = EPD_FRAME_4BPP_BYTES;
    uint32_t i;
    uint8_t nib = (uint8_t)((color & 0x0Fu) | ((color & 0x0Fu) << 4));
    EPD_SendCommand(0x10);
    for (i = 0; i < total; i++) {
        if ((i & 0x3FFU) == 0) {
            uapi_watchdog_kick();
        }
        EPD_SendData(nib);
    }
    EPD_refresh();
}

void EPD_display_part(const uint8_t *picData, uint16_t xstart, uint16_t ystart,
                      uint16_t image_width, uint16_t image_height)
{
    (void)xstart;
    (void)ystart;
    (void)image_width;
    (void)image_height;
    EPD_4IN_Display(picData);
}

void EPD_Show7Block(void)
{
    uint8_t palette[] = { EPD_BLACK, EPD_WHITE, EPD_YELLOW, EPD_RED, EPD_BLUE, EPD_GREEN };
    uint32_t bytes_per_row = EPD_WIDTH / 2u;
    uint32_t rows_per_stripe = EPD_HEIGHT / 6u;
    uint32_t idx = 0;
    uint8_t line[200];
    uint8_t s;

    for (s = 0; s < 6u; s++) {
        uint8_t byte_data = (uint8_t)((palette[s] << 4) | palette[s]);
        uint32_t row, col;
        for (row = 0; row < rows_per_stripe; row++) {
            for (col = 0; col < bytes_per_row; col++) {
                line[col] = byte_data;
            }
            if (idx == 0) {
                EPD_SendCommand(0x10);
            }
            for (col = 0; col < bytes_per_row; col++) {
                EPD_SendData(line[col]);
                idx++;
            }
            uapi_watchdog_kick();
        }
    }
    EPD_refresh();
}

void EPD_Clear(void)
{
    EPD_display_NUM(EPD_WHITE);
}

/** 1bpp → 4bpp，90° CW 旋转到面板 400×600 */
void EPD_display_1bpp(const uint8_t *buf, uint16_t width, uint16_t height)
{
    uint32_t erow, ecol;
    uint16_t bpr = (uint16_t)((width + 7u) / 8u);
    EPD_SendCommand(0x10);
    for (erow = 0; erow < EPD_HEIGHT; erow++) {
        uapi_watchdog_kick();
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
            EPD_SendData((uint8_t)((left << 4) | right));
        }
    }
    EPD_refresh();
}

/** 4bpp nibble，90° CW 旋转到面板 400×600 */
void EPD_display_4bpp(const uint8_t *buf, uint16_t width, uint16_t height)
{
    uint32_t erow, ecol;
    EPD_SendCommand(0x10);
    for (erow = 0; erow < EPD_HEIGHT; erow++) {
        uapi_watchdog_kick();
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
            EPD_SendData((uint8_t)((left << 4) | right));
        }
    }
    EPD_refresh();
}

void EPD_sleep(void)
{
    /* 与 ch4/EPD_4IN0E_Sleep 一致：仅 deep sleep，TurnOnDisplay 已执行 POWER_OFF */
    EPD_SendCommand(0x07);
    EPD_SendData(0xA5);
    WS63_Delay_ms(200);
}
