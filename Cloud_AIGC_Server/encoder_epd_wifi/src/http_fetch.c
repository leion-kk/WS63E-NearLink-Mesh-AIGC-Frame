/**
 * http_fetch.c
 * HTTP GET download via lwip BSD socket
 * Used to fetch BIN image data from Python Flask server
 */

#include "http_fetch.h"
#include "lwip/sockets.h"
#include "lwip/netdb.h"

#include <string.h>
#include <stdio.h>
#include "soc_osal.h"
#include "watchdog.h"

#define HTTP_LOG        "[HTTP]"
#define RECV_TIMEOUT_S  15

int http_get(const char *host, unsigned short port, const char *path,
             unsigned char *buf, unsigned int buf_size, unsigned int *out_len,
             http_progress_cb progress_cb)
{
    int sock = -1;
    char request[512];
    int req_len;
    int received = 0;
    int header_done = 0;
    unsigned int body_len = 0;

    /* 1. create TCP socket */
    sock = lwip_socket(AF_INET, SOCK_STREAM, 0);
    if (sock < 0) {
        osal_printk("%s::socket create fail\r\n", HTTP_LOG);
        return -1;
    }

    /* 2. set recv timeout */
    struct timeval tv;
    tv.tv_sec  = RECV_TIMEOUT_S;
    tv.tv_usec = 0;
    lwip_setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

    /* 3. connect to server */
    struct sockaddr_in server_addr;
    memset(&server_addr, 0, sizeof(server_addr));
    server_addr.sin_family = AF_INET;
    server_addr.sin_port   = htons(port);
    server_addr.sin_addr.s_addr = inet_addr(host);

    osal_printk("%s::connecting to %s:%d ...\r\n", HTTP_LOG, host, port);

    if (lwip_connect(sock, (struct sockaddr *)&server_addr, sizeof(server_addr)) < 0) {
        osal_printk("%s::connect to %s:%d fail (errno=%d)\r\n", HTTP_LOG, host, port, errno);
        lwip_close(sock);
        return -1;
    }
    osal_printk("%s::connected to %s:%d\r\n", HTTP_LOG, host, port);

    /* 4. send HTTP GET request */
    req_len = snprintf(request, sizeof(request),
        "GET %s HTTP/1.1\r\n"
        "Host: %s:%d\r\n"
        "Connection: close\r\n"
        "\r\n",
        path, host, port);

    if (lwip_send(sock, request, req_len, 0) < 0) {
        osal_printk("%s::send fail\r\n", HTTP_LOG);
        lwip_close(sock);
        return -1;
    }
    osal_printk("%s::request sent\r\n", HTTP_LOG);

    /* 5. receive response, skip HTTP header */
    char tmp[1024];
    while (1) {
        received = lwip_recv(sock, tmp, sizeof(tmp), 0);
        if (received <= 0) {
            break;
        }

        if (!header_done) {
            const char *p = tmp;
            int i;
            for (i = 0; i <= received - 4; i++) {
                if (p[i] == '\r' && p[i+1] == '\n' && p[i+2] == '\r' && p[i+3] == '\n') {
                    int skip = i + 4;
                    int body_in_this_chunk = received - skip;
                    if (body_in_this_chunk > 0 && body_len + body_in_this_chunk <= buf_size) {
                        memcpy(buf + body_len, tmp + skip, body_in_this_chunk);
                        body_len += body_in_this_chunk;
                    }
                    header_done = 1;
                    break;
                }
            }
        } else {
            if (body_len + received <= buf_size) {
                memcpy(buf + body_len, tmp, received);
                body_len += received;
                if (progress_cb) {
                    progress_cb(body_len, buf_size);
                }
            } else {
                osal_printk("%s::buf full, stop at %u\r\n", HTTP_LOG, body_len);
                break;
            }
        }
    }

    lwip_close(sock);

    *out_len = body_len;

    if (body_len > 0) {
        osal_printk("%s::downloaded %u bytes\r\n", HTTP_LOG, body_len);
        return 0;
    } else {
        osal_printk("%s::no body received\r\n", HTTP_LOG);
        return -1;
    }
}

int http_post(const char *host, unsigned short port, const char *path,
              const char *content_type,
              const unsigned char *body, unsigned int body_len,
              unsigned char *resp_buf, unsigned int resp_size,
              unsigned int *out_len)
{
    int sock = -1;
    char request[512];
    int req_len;
    int received = 0;
    int header_done = 0;
    unsigned int resp_len = 0;

    sock = lwip_socket(AF_INET, SOCK_STREAM, 0);
    if (sock < 0) return -1;

    struct timeval tv = { .tv_sec = 30, .tv_usec = 0 };
    lwip_setsockopt(sock, SOL_SOCKET, SO_RCVTIMEO, &tv, sizeof(tv));

    struct sockaddr_in server_addr;
    memset(&server_addr, 0, sizeof(server_addr));
    server_addr.sin_family = AF_INET;
    server_addr.sin_port = htons(port);
    server_addr.sin_addr.s_addr = inet_addr(host);

    osal_printk("%s::POST %s:%d%s (%u bytes)\r\n", HTTP_LOG, host, port, path, body_len);

    if (lwip_connect(sock, (struct sockaddr *)&server_addr, sizeof(server_addr)) < 0) {
        osal_printk("%s::POST connect fail\r\n", HTTP_LOG);
        lwip_close(sock);
        return -1;
    }

    req_len = snprintf(request, sizeof(request),
        "POST %s HTTP/1.1\r\n"
        "Host: %s:%d\r\n"
        "Content-Type: %s\r\n"
        "Content-Length: %u\r\n"
        "Connection: close\r\n"
        "\r\n",
        path, host, port, content_type, body_len);

    if (lwip_send(sock, request, req_len, 0) < 0) {
        lwip_close(sock);
        return -1;
    }

    /* 分块发送 body */
    unsigned int sent = 0;
    while (sent < body_len) {
        unsigned int chunk = body_len - sent;
        if (chunk > 4096) chunk = 4096;
        int n = lwip_send(sock, body + sent, chunk, 0);
        if (n <= 0) { lwip_close(sock); return -1; }
        sent += n;
        uapi_watchdog_kick();
    }
    osal_printk("%s::POST sent %u bytes\r\n", HTTP_LOG, sent);

    /* 接收响应 */
    char tmp[1024];
    while (1) {
        received = lwip_recv(sock, tmp, sizeof(tmp), 0);
        if (received <= 0) break;

        if (!header_done) {
            int i;
            for (i = 0; i <= received - 4; i++) {
                if (tmp[i] == '\r' && tmp[i+1] == '\n' &&
                    tmp[i+2] == '\r' && tmp[i+3] == '\n') {
                    int skip = i + 4;
                    int body_in_chunk = received - skip;
                    if (body_in_chunk > 0 && resp_len + body_in_chunk <= resp_size) {
                        memcpy(resp_buf + resp_len, tmp + skip, body_in_chunk);
                        resp_len += body_in_chunk;
                    }
                    header_done = 1;
                    break;
                }
            }
        } else {
            if (resp_len + received <= resp_size) {
                memcpy(resp_buf + resp_len, tmp, received);
                resp_len += received;
            } else {
                break;
            }
        }
    }

    lwip_close(sock);
    *out_len = resp_len;

    if (resp_len > 0) {
        osal_printk("%s::POST response %u bytes\r\n", HTTP_LOG, resp_len);
        return 0;
    }
    return -1;
}
