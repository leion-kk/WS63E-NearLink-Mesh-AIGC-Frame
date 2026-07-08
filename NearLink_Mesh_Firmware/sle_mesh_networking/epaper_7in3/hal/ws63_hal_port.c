
#include "ws63_hal_port.h"
#include "pinctrl.h"        
#include "gpio.h"           
#include "spi.h"            
#include "tcxo.h"           
#include "soc_osal.h"

#define PINMUX_MODE_GPIO    0
#define PINMUX_MODE_SPI     3
#define WS63_SPI_WRITE_TIMEOUT 1000U
#define EPD_BB_HALF_CLK_US  1U

static bool g_ws63_hw_ready = false;

static void WS63_DiagBusyLine(void)
{
    gpio_level_t lvl_curr;
    gpio_level_t lvl_down;
    gpio_level_t lvl_up;

    /* 通过内部上下拉对同一输入做A/B读回，判断是否被外部强驱动或悬空 */
    lvl_curr = uapi_gpio_get_val(EPD_BUSY_PIN);

    (void)uapi_pin_set_pull(EPD_BUSY_PIN, PIN_PULL_TYPE_DOWN);
    uapi_tcxo_delay_ms(2);
    lvl_down = uapi_gpio_get_val(EPD_BUSY_PIN);

    (void)uapi_pin_set_pull(EPD_BUSY_PIN, PIN_PULL_TYPE_UP);
    uapi_tcxo_delay_ms(2);
    lvl_up = uapi_gpio_get_val(EPD_BUSY_PIN);

    osal_printk("EPD BUSY diag: curr=%u down=%u up=%u\r\n",
        (uint32_t)lvl_curr, (uint32_t)lvl_down, (uint32_t)lvl_up);

    if ((lvl_down == 1) && (lvl_up == 1)) {
        osal_printk("EPD BUSY diag hint: line is held HIGH externally or wrong pin mapping\r\n");
    } else if ((lvl_down == 0) && (lvl_up == 1)) {
        osal_printk("EPD BUSY diag hint: line follows internal pull, possible floating/disconnected\r\n");
    } else if ((lvl_down == 0) && (lvl_up == 0)) {
        osal_printk("EPD BUSY diag hint: line is held LOW externally\r\n");
    }
}

bool WS63_Hardware_IsReady(void) {
    return g_ws63_hw_ready;
}

void WS63_Hardware_Init(void) {
    errcode_t ret;

    g_ws63_hw_ready = false;

    /* -- 动态分配的控制线配置为 GPIO 模式 (Mode 0) -- */
    ret = uapi_pin_set_mode(EPD_DC_PIN, EPD_DC_PIN_MODE);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux DC failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_pin_set_mode(EPD_RST_PIN, EPD_RST_PIN_MODE);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux RST failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_pin_set_mode(EPD_BUSY_PIN, EPD_BUSY_PIN_MODE);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux BUSY failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_pin_set_mode(EPD_PWR_PIN, PINMUX_MODE_GPIO);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux PWR failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_pin_set_mode(EPD_CS_PIN, EPD_CS_PIN_MODE);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux CS failed: 0x%x\r\n", ret);
        return;
    }

    /* -- 数据线配置：bit-bang走GPIO，硬件SPI走SPI复用 -- */
#if EPD_USE_BITBANG_SPI
    ret = uapi_pin_set_mode(EPD_BB_SCK_PIN, PINMUX_MODE_GPIO);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux BB_SCK failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_pin_set_mode(EPD_BB_MOSI_PIN, PINMUX_MODE_GPIO);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux BB_MOSI failed: 0x%x\r\n", ret);
        return;
    }
#else
    ret = uapi_pin_set_mode(EPD_BB_SCK_PIN, PINMUX_MODE_SPI);  /* SPI0_SCK */
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux SPI0_SCK failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_pin_set_mode(EPD_BB_MOSI_PIN, PINMUX_MODE_SPI); /* SPI0_OUT (MOSI) */
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux SPI0_MOSI failed: 0x%x\r\n", ret);
        return;
    }
    /* CS 使用软件GPIO控制，避免硬件片选与屏模块不匹配 */
    ret = uapi_pin_set_mode(11, PINMUX_MODE_SPI); /* SPI0_IN (MISO) */
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD pinmux SPI0_MISO failed: 0x%x\r\n", ret);
        return;
    }
#endif

    /* DC 与 RST 配置为推挽输出 */
    ret = uapi_gpio_set_dir(EPD_DC_PIN, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio dir DC failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_dir(EPD_RST_PIN, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio dir RST failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_dir(EPD_BUSY_PIN, GPIO_DIRECTION_INPUT);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio dir BUSY failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_dir(EPD_PWR_PIN, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio dir PWR failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_dir(EPD_CS_PIN, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio dir CS failed: 0x%x\r\n", ret);
        return;
    }
#if EPD_USE_BITBANG_SPI
    ret = uapi_gpio_set_dir(EPD_BB_SCK_PIN, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio dir BB_SCK failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_dir(EPD_BB_MOSI_PIN, GPIO_DIRECTION_OUTPUT);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio dir BB_MOSI failed: 0x%x\r\n", ret);
        return;
    }
#endif
    ret = uapi_pin_set_pull(EPD_BUSY_PIN, PIN_PULL_TYPE_UP);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD BUSY pull-up failed: 0x%x\r\n", ret);
        return;
    }
    WS63_DiagBusyLine();

    /* 默认拉高 RST 与 DC 以保持空闲电平 */
    ret = uapi_gpio_set_val(EPD_DC_PIN, 1);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio set DC failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_val(EPD_RST_PIN, 1);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio set RST failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_val(EPD_PWR_PIN, 1);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio set PWR failed: 0x%x\r\n", ret);
        return;
    }
    osal_printk("EPD PWR set: target=1 readback=%u\r\n", (uint32_t)uapi_gpio_get_val(EPD_PWR_PIN));
    ret = uapi_gpio_set_val(EPD_CS_PIN, 1);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio set CS failed: 0x%x\r\n", ret);
        return;
    }
    uapi_tcxo_delay_ms(100);

#if EPD_USE_BITBANG_SPI
#if EPD_BB_SPI_MODE == 3
    ret = uapi_gpio_set_val(EPD_BB_SCK_PIN, 1);
#else
    ret = uapi_gpio_set_val(EPD_BB_SCK_PIN, 0);
#endif
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio set BB_SCK failed: 0x%x\r\n", ret);
        return;
    }
    ret = uapi_gpio_set_val(EPD_BB_MOSI_PIN, 0);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD gpio set BB_MOSI failed: 0x%x\r\n", ret);
        return;
    }
    g_ws63_hw_ready = true;
    osal_printk("EPD pins: BUSY=%u CS=%u RST=%u PWR=%u DC=%u SCK=%u MOSI=%u\r\n",
        EPD_BUSY_PIN, EPD_CS_PIN, EPD_RST_PIN, EPD_PWR_PIN, EPD_DC_PIN,
        EPD_BB_SCK_PIN, EPD_BB_MOSI_PIN);
    osal_printk("EPD transport: bit-bang SPI mode=%u (pinmux dc/rst/busy/cs=%u/%u/%u/%u)\r\n",
        EPD_BB_SPI_MODE, EPD_DC_PIN_MODE, EPD_RST_PIN_MODE, EPD_BUSY_PIN_MODE, EPD_CS_PIN_MODE);
    return;
#endif

    /* 硬件 SPI0 极简初始化 */
    spi_attr_t spi_config = {0};
    spi_extra_attr_t spi_ext_config = {0};
    spi_config.freq_mhz = WS63_SPI_FREQ;            
    spi_config.is_slave = false;                    
    spi_config.slave_num = 1;
    spi_config.bus_clk = SPI_CLK_FREQ;
    spi_config.clk_polarity = 0;
    spi_config.clk_phase = 0;
    spi_config.frame_format = 0;
    spi_config.spi_frame_format = HAL_SPI_FRAME_FORMAT_STANDARD;
    spi_config.frame_size = HAL_SPI_FRAME_SIZE_8;   
    spi_config.tmod = HAL_SPI_TRANS_MODE_TXRX;
    spi_config.sste = 0;
    
    ret = uapi_spi_init(WS63_SPI_BUS_ID, &spi_config, &spi_ext_config);
    if (ret != ERRCODE_SUCC) {
        osal_printk("EPD spi init failed: 0x%x\r\n", ret);
        return;
    }
    g_ws63_hw_ready = true;
    osal_printk("EPD transport: hw SPI mode0 (pinmux dc/rst/busy/cs=%u/%u/%u/%u)\r\n",
        EPD_DC_PIN_MODE, EPD_RST_PIN_MODE, EPD_BUSY_PIN_MODE, EPD_CS_PIN_MODE);
}

void WS63_SPI_Begin(void) {
    if (!g_ws63_hw_ready) {
        return;
    }
    uapi_gpio_set_val(EPD_CS_PIN, 0);
}

void WS63_SPI_End(void) {
    if (!g_ws63_hw_ready) {
        return;
    }
    uapi_gpio_set_val(EPD_CS_PIN, 1);
}

void WS63_SPI_WriteByte(uint8_t data) {
#if EPD_USE_BITBANG_SPI
    if (!g_ws63_hw_ready) {
        return;
    }

    for (uint8_t i = 0; i < 8; i++) {
        uapi_gpio_set_val(EPD_BB_MOSI_PIN, (data & 0x80) ? 1 : 0);
#if EPD_BB_SPI_MODE == 3
        uapi_tcxo_delay_us(EPD_BB_HALF_CLK_US);
        uapi_gpio_set_val(EPD_BB_SCK_PIN, 0);
        uapi_tcxo_delay_us(EPD_BB_HALF_CLK_US);
        uapi_gpio_set_val(EPD_BB_SCK_PIN, 1);
        uapi_tcxo_delay_us(EPD_BB_HALF_CLK_US);
#else
        uapi_tcxo_delay_us(EPD_BB_HALF_CLK_US);
        uapi_gpio_set_val(EPD_BB_SCK_PIN, 1);
        uapi_tcxo_delay_us(EPD_BB_HALF_CLK_US);
        uapi_gpio_set_val(EPD_BB_SCK_PIN, 0);
        uapi_tcxo_delay_us(EPD_BB_HALF_CLK_US);
#endif
        data <<= 1;
    }
#else
    errcode_t ret;
    spi_xfer_data_t xfer_info = {0};
    static uint32_t s_spi_err_count = 0;

    if (!g_ws63_hw_ready) {
        return;
    }

    xfer_info.tx_buff = &data;
    xfer_info.tx_bytes = 1;
    xfer_info.rx_buff = NULL;
    xfer_info.rx_bytes = 0;
    ret = uapi_spi_master_write(WS63_SPI_BUS_ID, &xfer_info, WS63_SPI_WRITE_TIMEOUT);
    if (ret != ERRCODE_SUCC) {
        s_spi_err_count++;
        if (s_spi_err_count <= 5 || (s_spi_err_count % 200) == 0) {
            osal_printk("EPD spi write failed: 0x%x cnt=%u\r\n", ret, s_spi_err_count);
        }
    }
#endif
}

void WS63_GPIO_SetDC(uint8_t level) {
    uapi_gpio_set_val(EPD_DC_PIN, level ? 1 : 0);
}

void WS63_GPIO_SetRST(uint8_t level) {
    uapi_gpio_set_val(EPD_RST_PIN, level ? 1 : 0);
}

uint8_t WS63_GPIO_GetBUSY(void) {
    gpio_level_t val = uapi_gpio_get_val(EPD_BUSY_PIN);
    return (uint8_t)val;
}

void WS63_Delay_ms(uint32_t ms) {
    uapi_tcxo_delay_ms(ms);
}