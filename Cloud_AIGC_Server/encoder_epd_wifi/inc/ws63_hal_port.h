#ifndef WS63_HAL_PORT_H
#define WS63_HAL_PORT_H

#include <stdint.h>
#include <stdbool.h>

/* SPI 硬件配置 */
#define WS63_SPI_BUS_ID  0
#define WS63_SPI_FREQ    1  /* 1MHz，先保证连线容错 */

/* 对照实验开关：1=bit-bang(GPIO拍电报)，0=硬件SPI */
#define EPD_USE_BITBANG_SPI 1

/* bit-bang SPI模式：0=Mode0(CPOL=0,CPHA=0), 3=Mode3(CPOL=1,CPHA=1) */
#define EPD_BB_SPI_MODE 0

/* bit-bang 使用的物理引脚 */
#define EPD_BB_SCK_PIN   7
#define EPD_BB_MOSI_PIN  9

/* 控制线 pinmux 模式（用于快速对照 united 项目的模式差异） */
#define EPD_DC_PIN_MODE    4
#define EPD_RST_PIN_MODE   0
#define EPD_BUSY_PIN_MODE  0
#define EPD_CS_PIN_MODE  2

/* BUSY 极性：0=BUSY低电平表示忙，1=BUSY高电平表示忙 */
#define EPD_BUSY_ACTIVE_LEVEL 0

/* 复位时序参数（ms） */
#define EPD_RST_HIGH_PRE_MS   200
#define EPD_RST_LOW_MS        2
#define EPD_RST_HIGH_POST_MS  200

/* 全帧传输节流：每发送N字节，额外延时M毫秒；0表示关闭 */
#define EPD_TX_THROTTLE_EVERY_BYTES 2000
#define EPD_TX_THROTTLE_DELAY_MS    0

/* BUSY等待策略：1=按引脚等待，0=忽略BUSY并使用固定延时 */
#define EPD_USE_BUSY_PIN_WAIT 1
#define EPD_BUSY_FALLBACK_DELAY_MS 800
/* 当进入时BUSY不在忙态，继续探测N毫秒用于捕获“延迟忙脉冲” */
#define EPD_BUSY_SKIP_PROBE_MS 300

/* GPIO 引脚映射（改接到空闲引脚，避免与 OLED 冲突） */
#define EPD_CS_PIN       4     /* GPIO_04 */
#define EPD_DC_PIN       5     /* GPIO_05 */
#define EPD_RST_PIN      8     /* GPIO_08 */
#define EPD_BUSY_PIN     0     /* GPIO_00 */
/* EPD_PWR_PIN 不接，墨水屏直接通电 */

/* 暴露给上层的底层接口 */
void WS63_Hardware_Init(void);
bool WS63_Hardware_IsReady(void);
void WS63_SPI_Begin(void);
void WS63_SPI_End(void);
void WS63_SPI_WriteByte(uint8_t data);
void WS63_GPIO_SetDC(uint8_t level);
void WS63_GPIO_SetRST(uint8_t level);
uint8_t WS63_GPIO_GetBUSY(void);
void WS63_Delay_ms(uint32_t ms);

#endif /* WS63_HAL_PORT_H */