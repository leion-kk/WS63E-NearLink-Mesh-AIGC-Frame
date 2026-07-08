#ifndef WS63_HAL_PORT_H
#define WS63_HAL_PORT_H

#include <stdint.h>
#include <stdbool.h>

/* Kconfig 引脚（MAX mesh menu）覆盖默认值；fallback 对齐 ch2/epd_test */
#ifdef CONFIG_MAX_MESH_EPD_DC_PIN
#define EPD_DC_PIN       CONFIG_MAX_MESH_EPD_DC_PIN
#elif defined(CONFIG_TEST_MESH_EPD_DC_PIN)
#define EPD_DC_PIN       CONFIG_TEST_MESH_EPD_DC_PIN
#else
#define EPD_DC_PIN       11
#endif
#ifdef CONFIG_MAX_MESH_EPD_RST_PIN
#define EPD_RST_PIN      CONFIG_MAX_MESH_EPD_RST_PIN
#elif defined(CONFIG_TEST_MESH_EPD_RST_PIN)
#define EPD_RST_PIN      CONFIG_TEST_MESH_EPD_RST_PIN
#else
#define EPD_RST_PIN      12
#endif
#ifdef CONFIG_MAX_MESH_EPD_BUSY_PIN
#define EPD_BUSY_PIN     CONFIG_MAX_MESH_EPD_BUSY_PIN
#elif defined(CONFIG_TEST_MESH_EPD_BUSY_PIN)
#define EPD_BUSY_PIN     CONFIG_TEST_MESH_EPD_BUSY_PIN
#else
#define EPD_BUSY_PIN     14
#endif
#ifdef CONFIG_MAX_MESH_EPD_PWR_PIN
#define EPD_PWR_PIN      CONFIG_MAX_MESH_EPD_PWR_PIN
#elif defined(CONFIG_TEST_MESH_EPD_PWR_PIN)
#define EPD_PWR_PIN      CONFIG_TEST_MESH_EPD_PWR_PIN
#else
#define EPD_PWR_PIN      6
#endif
#ifdef CONFIG_MAX_MESH_EPD_CS_PIN
#define EPD_CS_PIN       CONFIG_MAX_MESH_EPD_CS_PIN
#elif defined(CONFIG_TEST_MESH_EPD_CS_PIN)
#define EPD_CS_PIN       CONFIG_TEST_MESH_EPD_CS_PIN
#else
#define EPD_CS_PIN       10
#endif
#ifdef CONFIG_MAX_MESH_EPD_CLK_PIN
#define EPD_BB_SCK_PIN   CONFIG_MAX_MESH_EPD_CLK_PIN
#elif defined(CONFIG_TEST_MESH_EPD_CLK_PIN)
#define EPD_BB_SCK_PIN   CONFIG_TEST_MESH_EPD_CLK_PIN
#else
#define EPD_BB_SCK_PIN   7
#endif
#ifdef CONFIG_MAX_MESH_EPD_DIN_PIN
#define EPD_BB_MOSI_PIN  CONFIG_MAX_MESH_EPD_DIN_PIN
#elif defined(CONFIG_TEST_MESH_EPD_DIN_PIN)
#define EPD_BB_MOSI_PIN  CONFIG_TEST_MESH_EPD_DIN_PIN
#else
#define EPD_BB_MOSI_PIN  9
#endif

/* SPI 硬件配置 */
#define WS63_SPI_BUS_ID  0
#define WS63_SPI_FREQ    1

#define EPD_USE_BITBANG_SPI 1
#define EPD_BB_SPI_MODE 0

#define EPD_DC_PIN_MODE    0
#define EPD_RST_PIN_MODE   0
#define EPD_BUSY_PIN_MODE  0
#define EPD_CS_PIN_MODE    0

#define EPD_BUSY_ACTIVE_LEVEL 0

#define EPD_RST_HIGH_PRE_MS   200
#define EPD_RST_LOW_MS        2
#define EPD_RST_HIGH_POST_MS  200

#define EPD_TX_THROTTLE_EVERY_BYTES 500
#define EPD_TX_THROTTLE_DELAY_MS    1

#define EPD_USE_BUSY_PIN_WAIT 1
#define EPD_BUSY_FALLBACK_DELAY_MS 800
#define EPD_BUSY_SKIP_PROBE_MS 300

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
