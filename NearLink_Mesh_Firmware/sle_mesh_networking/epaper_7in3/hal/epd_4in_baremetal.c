/**
 * @file    epd_4in_baremetal.c
 * @brief   7.3寸 E6 全彩电子墨水屏 (800x480) 指令与时序实现
 *          从 ch4 waveshare_epd_7in3e.c 移植，适配 epd_test 的 HAL 层
 */
#include "epd_4in_baremetal.h"
#include "ws63_hal_port.h"
#include <stddef.h>
#include "soc_osal.h"
#include "watchdog.h"

static void EPD_SendCommand(uint8_t cmd) {
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(0);
    WS63_SPI_WriteByte(cmd);
    WS63_SPI_End();
}

static void EPD_SendData(uint8_t data) {
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(1);
    WS63_SPI_WriteByte(data);
    WS63_SPI_End();
}

static void EPD_SendDataBuffer(const uint8_t *buf, uint32_t len) {
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(1);
    for (uint32_t i = 0; i < len; i++) {
        WS63_SPI_WriteByte(buf[i]);
#if EPD_TX_THROTTLE_EVERY_BYTES > 0
        if ((i % EPD_TX_THROTTLE_EVERY_BYTES) == 0) {
            WS63_Delay_ms(EPD_TX_THROTTLE_DELAY_MS);
        }
#endif
        /* bit-bang 全帧发送较慢，周期性让出CPU并喂狗 */
        if ((i & 0x3FFU) == 0) {
            uapi_watchdog_kick();
            osal_yield();
        }
    }
    WS63_SPI_End();
}

static void EPD_WaitBusy(void) {
#if !EPD_USE_BUSY_PIN_WAIT
    osal_printk("EPD busy wait bypassed, fallback delay=%u ms\r\n", EPD_BUSY_FALLBACK_DELAY_MS);
    WS63_Delay_ms(EPD_BUSY_FALLBACK_DELAY_MS);
    return;
#else
    uint32_t timeout_counter_ms = 45000; 
    uint32_t waited_ms = 0;
    bool timeout = false;
    bool saw_late_active = false;
    uint32_t late_active_wait_ms = 0;
    uint8_t busy_at_enter = WS63_GPIO_GetBUSY();

    osal_printk("EPD busy wait enter: active=%u enter_level=%u timeout=%u ms\r\n",
        EPD_BUSY_ACTIVE_LEVEL, busy_at_enter, timeout_counter_ms);

#if EPD_BUSY_ACTIVE_LEVEL
    while (WS63_GPIO_GetBUSY() == 1) {
#else
    while (WS63_GPIO_GetBUSY() == 0) {
#endif
        WS63_Delay_ms(10);  
        waited_ms += 10;
        if ((waited_ms % 500U) == 0U) {
            uapi_watchdog_kick();
            osal_yield();
            if ((waited_ms % 5000U) == 0U) {
                osal_printk("EPD busy waiting: %u ms level=%u\r\n",
                    waited_ms, WS63_GPIO_GetBUSY());
            }
        }
        if (timeout_counter_ms >= 10) {
            timeout_counter_ms -= 10;
        } else {
            timeout = true;
            osal_printk("EPD busy wait timeout: level=%u waited=%u ms\r\n", WS63_GPIO_GetBUSY(), waited_ms);
            break; /* 超时强退防死机 */
        }
    }

    if (waited_ms == 0) {
        for (uint32_t probe_ms = 0; probe_ms < EPD_BUSY_SKIP_PROBE_MS; probe_ms++) {
            uint8_t level = WS63_GPIO_GetBUSY();
#if EPD_BUSY_ACTIVE_LEVEL
            if (level == 1) {
#else
            if (level == 0) {
#endif
                saw_late_active = true;
                break;
            }
            WS63_Delay_ms(1);
            if ((probe_ms & 0x3FU) == 0U) {
                uapi_watchdog_kick();
            }
        }

        if (!saw_late_active) {
            osal_printk("EPD busy skipped (entry=%u, no active pulse in %u ms)\r\n",
                busy_at_enter, EPD_BUSY_SKIP_PROBE_MS);
        } else {
#if EPD_BUSY_ACTIVE_LEVEL
            while (WS63_GPIO_GetBUSY() == 1) {
#else
            while (WS63_GPIO_GetBUSY() == 0) {
#endif
                WS63_Delay_ms(10);
                late_active_wait_ms += 10;
                if ((late_active_wait_ms % 500U) == 0U) {
                    uapi_watchdog_kick();
                    osal_yield();
                }
                if (late_active_wait_ms >= timeout_counter_ms) {
                    timeout = true;
                    osal_printk("EPD busy late-active timeout: level=%u waited=%u ms\r\n",
                        WS63_GPIO_GetBUSY(), late_active_wait_ms);
                    break;
                }
            }

            if (!timeout) {
                osal_printk("EPD busy late-active observed: exit_level=%u waited=%u ms\r\n",
                    WS63_GPIO_GetBUSY(), late_active_wait_ms);
            }
        }
    } else if (!timeout) {
        osal_printk("EPD busy wait exit: level=%u waited=%u ms\r\n", WS63_GPIO_GetBUSY(), waited_ms);
    }

    WS63_Delay_ms(100); 
#endif
}

void EPD_4IN_Init(void) {
    WS63_GPIO_SetRST(1);
    WS63_Delay_ms(EPD_RST_HIGH_PRE_MS);
    WS63_GPIO_SetRST(0);
    WS63_Delay_ms(EPD_RST_LOW_MS);
    WS63_GPIO_SetRST(1);
    WS63_Delay_ms(EPD_RST_HIGH_POST_MS);

    osal_printk("EPD init cfg: busy_active=%u rst(ms)=%u/%u/%u\r\n",
        EPD_BUSY_ACTIVE_LEVEL, EPD_RST_HIGH_PRE_MS, EPD_RST_LOW_MS, EPD_RST_HIGH_POST_MS);
    osal_printk("EPD tx throttle: every=%u delay_ms=%u bb_mode=%u busy_wait=%u\r\n",
        EPD_TX_THROTTLE_EVERY_BYTES, EPD_TX_THROTTLE_DELAY_MS, EPD_BB_SPI_MODE, EPD_USE_BUSY_PIN_WAIT);

    EPD_WaitBusy();
    WS63_Delay_ms(30);

    /* 7.3寸 E6 面板完整初始化序列（从 waveshare_epd_7in3e.c 移植） */
    EPD_SendCommand(0xAA);
    EPD_SendData(0x49); EPD_SendData(0x55); EPD_SendData(0x20);
    EPD_SendData(0x08); EPD_SendData(0x09); EPD_SendData(0x18);

    EPD_SendCommand(0x01);
    EPD_SendData(0x3F); EPD_SendData(0x00);
    EPD_SendData(0x32); EPD_SendData(0x2A);
    EPD_SendData(0x0E); EPD_SendData(0x2A);

    EPD_SendCommand(0x00);
    EPD_SendData(0x5F); EPD_SendData(0x69);

    EPD_SendCommand(0x03);
    EPD_SendData(0x00); EPD_SendData(0x54); EPD_SendData(0x00); EPD_SendData(0x44);

    EPD_SendCommand(0x05);
    EPD_SendData(0x40); EPD_SendData(0x1F); EPD_SendData(0x1F); EPD_SendData(0x2C);

    EPD_SendCommand(0x06);
    EPD_SendData(0x6F); EPD_SendData(0x1F); EPD_SendData(0x1F); EPD_SendData(0x22);

    EPD_SendCommand(0x08);
    EPD_SendData(0x6F); EPD_SendData(0x1F); EPD_SendData(0x1F); EPD_SendData(0x22);

    EPD_SendCommand(0x13);
    EPD_SendData(0x00); EPD_SendData(0x04);

    EPD_SendCommand(0x30);
    EPD_SendData(0x3C);

    EPD_SendCommand(0x41);
    EPD_SendData(0x00);

    EPD_SendCommand(0x50);
    EPD_SendData(0x3F);

    EPD_SendCommand(0x60);
    EPD_SendData(0x02); EPD_SendData(0x00);

    /* 0x61: 分辨率设置 — 800x480 */
    EPD_SendCommand(0x61);
    EPD_SendData(0x03); EPD_SendData(0x20);  /* 800 = 0x0320 */
    EPD_SendData(0x01); EPD_SendData(0xE0);  /* 480 = 0x01E0 */

    EPD_SendCommand(0x82);
    EPD_SendData(0x1E);

    EPD_SendCommand(0x84);
    EPD_SendData(0x00);

    EPD_SendCommand(0x86);
    EPD_SendData(0x00);

    EPD_SendCommand(0xE3);
    EPD_SendData(0x2F);

    EPD_SendCommand(0xE0);
    EPD_SendData(0x00);

    EPD_SendCommand(0xE6);
    EPD_SendData(0x00);

    EPD_WaitBusy();
}

static void EPD_TurnOnDisplay(void) {
    EPD_SendCommand(0x04); 
    EPD_WaitBusy();
    WS63_Delay_ms(200);

    /* 0x06: 刷新参数 — 7.3寸 E6 最后一位是 0x49（区别于 4寸的 0x27） */
    EPD_SendCommand(0x06);
    EPD_SendData(0x6F); EPD_SendData(0x1F);
    EPD_SendData(0x17); EPD_SendData(0x49);
    WS63_Delay_ms(200);

    EPD_SendCommand(0x12); 
    EPD_SendData(0x00);
    EPD_WaitBusy(); /* 全局刷新，耗时最长 */

    EPD_SendCommand(0x02); 
    EPD_SendData(0x00);
    EPD_WaitBusy();
}

void EPD_4IN_Display(const uint8_t *image_buffer) {
    uint32_t total_bytes = (EPD_WIDTH / 2) * EPD_HEIGHT;
    EPD_SendCommand(0x10);
    EPD_SendDataBuffer(image_buffer, total_bytes);
    EPD_TurnOnDisplay();
}

void EPD_4IN_Refresh(void)
{
    EPD_TurnOnDisplay();
}