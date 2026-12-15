package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.common.exception.BusinessException;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.ResultCode;
import com.aiapp.activityassistant.dto.LogQuery;
import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.SysLog;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.mapper.SysLogMapper;
import com.aiapp.activityassistant.vo.LogBehaviorVO;
import com.aiapp.activityassistant.vo.LogOverviewVO;
import com.aiapp.activityassistant.vo.LogRecommendationVO;
import com.aiapp.activityassistant.vo.SysLogVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：系统日志分页、概览、行为分析、推荐与清空。
 */
@ExtendWith(MockitoExtension.class)
class LogServiceImplTest {

    @Mock
    private ActivityMapper activityMapper;
    @Mock
    private SysLogMapper sysLogMapper;

    private LogServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new LogServiceImpl(activityMapper);
        ReflectionTestUtils.setField(service, "baseMapper", sysLogMapper);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysLog.class);
    }

    @Test
    @DisplayName("分页查询会映射记录并转换耗时字段")
    void pageMapsRecordsAndDuration() {
        SysLog log = new SysLog();
        log.setId(1L);
        log.setLogType("api");
        log.setModule("活动");
        log.setOperation("list");
        log.setMethod("GET");
        log.setRequestUri("/activities");
        log.setUserId(2L);
        log.setUserName("admin");
        log.setStatusCode(200);
        log.setDuration(1500L);
        log.setSuccess(1);
        log.setCreateTime(LocalDateTime.now());
        when(sysLogMapper.selectPage(any(Page.class), any())).thenAnswer(invocation -> {
            Page<SysLog> page = invocation.getArgument(0);
            page.setRecords(List.of(log));
            page.setTotal(1);
            return page;
        });
        LogQuery query = new LogQuery();
        query.setPage(1L);
        query.setSize(10L);
        query.setLogType("api");
        query.setKeyword("admin");

        PageVO<SysLogVO> result = service.page(query);

        assertEquals(1, result.getTotal());
        assertEquals(1, result.getRecords().size());
        SysLogVO vo = result.getRecords().get(0);
        assertEquals("api", vo.getLogType());
        assertEquals("admin", vo.getUserName());
        assertEquals(1500, vo.getDuration());
        assertEquals(200, vo.getStatusCode());
        assertEquals(1, vo.getSuccess());
        assertNotNull(vo.getCreateTime());
    }

    @Test
    @DisplayName("概览为空时返回空对象，非空时原样返回")
    void overviewHandlesNull() {
        when(sysLogMapper.selectOverview()).thenReturn(null);
        assertNotNull(service.overview());

        LogOverviewVO overview = new LogOverviewVO();
        overview.setTotalCalls(8);
        when(sysLogMapper.selectOverview()).thenReturn(overview);
        assertEquals(8, service.overview().getTotalCalls());
    }

    @Test
    @DisplayName("模块下拉直接使用 Mapper 结果")
    void modulesDelegatesToMapper() {
        when(sysLogMapper.selectModules()).thenReturn(List.of("活动", "日志"));
        assertEquals(List.of("活动", "日志"), service.modules());
    }

    @Test
    @DisplayName("行为分析将天数限制到 90 并补齐 0-23 点")
    void behaviorClampsDaysAndFillsHours() {
        when(sysLogMapper.selectHotActivities(90)).thenReturn(null);
        LogBehaviorVO.ActiveHour first = new LogBehaviorVO.ActiveHour();
        first.setHour(1);
        first.setTotal(2);
        LogBehaviorVO.ActiveHour second = new LogBehaviorVO.ActiveHour();
        second.setHour(1);
        second.setTotal(3);
        LogBehaviorVO.ActiveHour nullTotal = new LogBehaviorVO.ActiveHour();
        nullTotal.setHour(2);
        nullTotal.setTotal(null);
        LogBehaviorVO.ActiveHour nullHour = new LogBehaviorVO.ActiveHour();
        nullHour.setHour(null);
        nullHour.setTotal(9);
        when(sysLogMapper.selectActiveHours(90)).thenReturn(List.of(first, second, nullTotal, nullHour));

        LogBehaviorVO vo = service.behavior(1000);

        assertEquals(90, vo.getDays());
        assertTrue(vo.getHotActivities().isEmpty());
        assertEquals(24, vo.getActiveHours().size());
        assertEquals(0, vo.getActiveHours().get(0).getTotal());
        assertEquals(5, vo.getActiveHours().get(1).getTotal());
        assertEquals(0, vo.getActiveHours().get(2).getTotal());
    }

    @Test
    @DisplayName("行为分析天数下限为 1")
    void behaviorClampsMinimumDays() {
        when(sysLogMapper.selectHotActivities(1)).thenReturn(List.of());
        when(sysLogMapper.selectActiveHours(1)).thenReturn(List.of());

        assertEquals(1, service.behavior(0).getDays());
    }

    @Test
    @DisplayName("相关推荐在活动不存在时抛 NOT_FOUND，存在时返回关联活动")
    void recommendChecksActivityAndReturnsItems() {
        when(activityMapper.selectById(10L)).thenReturn(null);
        BusinessException exception = assertThrows(BusinessException.class,
                () -> service.recommend(10L));
        assertEquals(ResultCode.NOT_FOUND.getCode(), exception.getCode());

        Activity activity = new Activity();
        activity.setId(10L);
        activity.setTitle("元旦晚会");
        when(activityMapper.selectById(10L)).thenReturn(activity);
        when(sysLogMapper.selectRelatedActivities(10L, 30)).thenReturn(null);

        LogRecommendationVO vo = service.recommend(10L);

        assertEquals("元旦晚会", vo.getActivityName());
        assertTrue(vo.getItems().isEmpty());
    }

    @Test
    @DisplayName("清空日志委托 Mapper 物理删除")
    void clearDelegatesToMapper() {
        service.clear();
        verify(sysLogMapper).purgeAll();
    }

    @Test
    @DisplayName("异步写日志失败不会影响主流程")
    void saveAsyncSwallowsExceptions() {
        SysLog log = new SysLog();
        doThrow(new RuntimeException("db down")).when(sysLogMapper).insert(any(SysLog.class));

        service.saveAsync(log);

        verify(sysLogMapper).insert(log);
    }
}
