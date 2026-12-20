package com.aiapp.activityassistant.config;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.boot.ApplicationArguments;
import org.springframework.jdbc.core.JdbcTemplate;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

/**
 * 单元测试：启动时聊天消息表的幂等初始化与失败降级。
 */
@ExtendWith(MockitoExtension.class)
class ChatMessageTableInitializerTest {

    @Mock
    private JdbcTemplate jdbcTemplate;

    private ChatMessageTableInitializer initializer;

    @BeforeEach
    void setUp() {
        initializer = new ChatMessageTableInitializer(jdbcTemplate);
    }

    @Test
    @DisplayName("启动时执行幂等建表语句")
    void createsTableWithIfNotExists() {
        initializer.run(mock(ApplicationArguments.class));

        ArgumentCaptor<String> captor = ArgumentCaptor.forClass(String.class);
        verify(jdbcTemplate).execute(captor.capture());
        String ddl = captor.getValue();
        assertTrue(ddl.contains("CREATE TABLE IF NOT EXISTS `chat_message`"));
        assertTrue(ddl.contains("idx_chat_activity_time"));
    }

    @Test
    @DisplayName("建表失败只告警不阻断启动")
    void failureDoesNotBreakStartup() {
        doThrow(new RuntimeException("no DDL permission")).when(jdbcTemplate).execute(anyString());

        assertDoesNotThrow(() -> initializer.run(mock(ApplicationArguments.class)));
    }
}
