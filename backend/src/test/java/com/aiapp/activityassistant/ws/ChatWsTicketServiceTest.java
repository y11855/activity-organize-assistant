package com.aiapp.activityassistant.ws;

import com.aiapp.activityassistant.common.redis.RedisService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：WebSocket 一次性票据签发与消费。
 */
@ExtendWith(MockitoExtension.class)
class ChatWsTicketServiceTest {

    @Mock
    private RedisService redisService;

    private ChatWsTicketService service;

    @BeforeEach
    void setUp() {
        service = new ChatWsTicketService(redisService);
    }

    @Test
    @DisplayName("签发票据时写入 userId:activityId 并设置 60 秒过期")
    void issueStoresTicket() {
        String ticket = service.issue(1L, 10L);

        assertNotNull(ticket);
        assertTrue(ticket.length() >= 32);
        verify(redisService).set(eq("chat:ws-ticket:" + ticket), eq("1:10"),
                eq(Duration.ofSeconds(60)));
    }

    @Test
    @DisplayName("消费成功时返回票据绑定并删除 key")
    void consumeReturnsTicketAndDeletesKey() {
        when(redisService.get("chat:ws-ticket:abc")).thenReturn("1:10");

        ChatWsTicketService.Ticket ticket = service.consume("abc");

        assertEquals(1L, ticket.userId());
        assertEquals(10L, ticket.activityId());
        verify(redisService).delete("chat:ws-ticket:abc");
    }

    @Test
    @DisplayName("空票据、不存在票据与格式异常票据均返回 null")
    void invalidTicketReturnsNull() {
        assertNull(service.consume(null));
        assertNull(service.consume(" "));

        when(redisService.get("chat:ws-ticket:abc")).thenReturn(null);
        assertNull(service.consume("abc"));

        when(redisService.get("chat:ws-ticket:bad")).thenReturn("bad-value");
        assertNull(service.consume("bad"));
        verify(redisService, org.mockito.Mockito.times(1)).delete("chat:ws-ticket:bad");
    }
}
