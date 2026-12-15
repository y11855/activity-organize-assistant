package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.ActivityEventLogSaveDTO;
import com.aiapp.activityassistant.entity.ActivityEventLog;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ActivityEventLogMapper;
import com.aiapp.activityassistant.service.ActivityService;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.ActivityEventLogVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：活动事件日志记录、查询与删除归属校验。
 */
@ExtendWith(MockitoExtension.class)
class ActivityEventLogServiceImplTest {

    @Mock
    private ActivityEventLogMapper eventLogMapper;
    @Mock
    private ActivityService activityService;
    @Mock
    private UserService userService;

    private ActivityEventLogServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new ActivityEventLogServiceImpl(eventLogMapper, activityService, userService);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), ActivityEventLog.class);
        UserContext.setCurrentUser(1L, List.of("leader"), List.of("activity:manage"));
    }

    @AfterEach
    void tearDown() {
        UserContext.clear();
    }

    @Test
    @DisplayName("新增事件校验管理权限、补齐时间并写入记录人")
    void addFillsDefaultsAndSaves() {
        ActivityEventLogSaveDTO dto = new ActivityEventLogSaveDTO();
        dto.setEventType(2);
        dto.setContent("确定场地");
        doAnswer(invocation -> {
            ActivityEventLog log = invocation.getArgument(0);
            log.setId(8L);
            return 1;
        }).when(eventLogMapper).insert(any(ActivityEventLog.class));

        Long id = service.add(10L, dto);

        assertEquals(8L, id);
        verify(activityService).checkManage(10L, "activity:manage");
        ArgumentCaptor<ActivityEventLog> captor = ArgumentCaptor.forClass(ActivityEventLog.class);
        verify(eventLogMapper).insert(captor.capture());
        ActivityEventLog saved = captor.getValue();
        assertEquals(10L, saved.getActivityId());
        assertEquals(1L, saved.getRecorderId());
        assertEquals(2, saved.getEventType());
        assertEquals("确定场地", saved.getContent());
        assertNotNull(saved.getOccurredAt());
    }

    @Test
    @DisplayName("查询事件会按记录人批量补姓名")
    void listFillsRecorderNames() {
        ActivityEventLog first = event(1L, 2L, "事件一");
        ActivityEventLog second = event(2L, 3L, "事件二");
        when(eventLogMapper.selectList(any())).thenReturn(List.of(first, second));
        User user = new User();
        user.setId(3L);
        user.setNickname("王五");
        when(userService.listByIds(any())).thenReturn(List.of(user));

        List<ActivityEventLogVO> list = service.listByActivity(10L, 2);

        verify(activityService).checkAccess(10L);
        assertEquals(2, list.size());
        assertEquals("", list.get(0).getRecorderName());
        assertEquals("王五", list.get(1).getRecorderName());
    }

    @Test
    @DisplayName("查询空列表直接返回空集合")
    void listEmptyReturnsEmpty() {
        when(eventLogMapper.selectList(any())).thenReturn(List.of());

        assertTrue(service.listByActivity(10L, null).isEmpty());
        verifyNoInteractions(userService);
    }

    @Test
    @DisplayName("删除事件校验活动归属，不匹配时抛 NOT_FOUND")
    void deleteChecksOwnership() {
        ActivityEventLog log = event(5L, 1L, "事件");
        when(eventLogMapper.selectById(5L)).thenReturn(log);

        service.delete(10L, 5L);
        verify(eventLogMapper).deleteById(5L);

        log.setActivityId(11L);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.delete(10L, 5L));
        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());
    }

    private ActivityEventLog event(Long id, Long recorderId, String content) {
        ActivityEventLog log = new ActivityEventLog();
        log.setId(id);
        log.setActivityId(10L);
        log.setRecorderId(recorderId);
        log.setEventType(1);
        log.setContent(content);
        log.setOccurredAt(LocalDateTime.now());
        return log;
    }
}
