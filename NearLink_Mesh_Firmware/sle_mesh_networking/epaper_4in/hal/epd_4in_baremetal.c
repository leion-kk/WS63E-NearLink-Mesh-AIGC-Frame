/**
 * @file    epd_4in_baremetal.c
 * @brief   微雪 4寸全彩电子墨水屏 (E) 指令与时序实现
 */
#include "epd_4in_baremetal.h"
#include "ws63_hal_port.h"
#include <stddef.h>
#include "soc_osal.h"
#include "watchdog.h"

static void epd4in_send_command(uint8_t cmd) {
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(0);
    WS63_SPI_WriteByte(cmd);
    WS63_SPI_End();
}

static void epd4in_send_data(uint8_t data) {
    WS63_SPI_Begin();
    WS63_GPIO_SetDC(1);
    WS63_SPI_WriteByte(data);
    WS63_SPI_End();
}

static void epd4in_send_data_buffer(const uint8_t *buf, uint32_t len) {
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

    /* 核心面板配置流 */
    epd4in_send_command(0xAA); 
    epd4in_send_data(0x49); epd4in_send_data(0x55); epd4in_send_data(0x20); 
    epd4in_send_data(0x08); epd4in_send_data(0x09); epd4in_send_data(0x18);

    epd4in_send_command(0x01); epd4in_send_data(0x3F);
    epd4in_send_command(0x00); epd4in_send_data(0x5F); epd4in_send_data(0x69);
    epd4in_send_command(0x05); epd4in_send_data(0x40); epd4in_send_data(0x1F); epd4in_send_data(0x1F); epd4in_send_data(0x2C);
    epd4in_send_command(0x08); epd4in_send_data(0x6F); epd4in_send_data(0x1F); epd4in_send_data(0x1F); epd4in_send_data(0x22);
    epd4in_send_command(0x06); epd4in_send_data(0x6F); epd4in_send_data(0x1F); epd4in_send_data(0x17); epd4in_send_data(0x17);
    epd4in_send_command(0x03); epd4in_send_data(0x00); epd4in_send_data(0x54); epd4in_send_data(0x00); epd4in_send_data(0x44);
    epd4in_send_command(0x60); epd4in_send_data(0x02); epd4in_send_data(0x00);
    epd4in_send_command(0x30); epd4in_send_data(0x08);
    epd4in_send_command(0x50); epd4in_send_data(0x3F);
    epd4in_send_command(0x61); epd4in_send_data(0x01); epd4in_send_data(0x90); epd4in_send_data(0x02); epd4in_send_data(0x58);
    epd4in_send_command(0xE3); epd4in_send_data(0x2F);
    epd4in_send_command(0x84); epd4in_send_data(0x01);
    
    EPD_WaitBusy(); 
}

static void EPD_TurnOnDisplay(void) {
    epd4in_send_command(0x04); 
    EPD_WaitBusy();
    WS63_Delay_ms(200);

    epd4in_send_command(0x06);
    epd4in_send_data(0x6F); epd4in_send_data(0x1F);
    epd4in_send_data(0x17); epd4in_send_data(0x27);
    WS63_Delay_ms(200);

    epd4in_send_command(0x12); 
    epd4in_send_data(0x00);
    EPD_WaitBusy(); /* 全局刷新，耗时最长 */

    epd4in_send_command(0x02); 
    epd4in_send_data(0x00);
    EPD_WaitBusy();
}

void EPD_4IN_Display(const uint8_t *image_buffer) {
    uint32_t total_bytes = (EPD_WIDTH / 2) * EPD_HEIGHT;
    epd4in_send_command(0x10);
    epd4in_send_data_buffer(image_buffer, total_bytes);
    EPD_TurnOnDisplay();
}

void EPD_4IN_Refresh(void)
{
    EPD_TurnOnDisplay();
}