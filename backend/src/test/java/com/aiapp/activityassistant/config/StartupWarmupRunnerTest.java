package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.entity.Activity;
import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.ActivityMapper;
import com.aiapp.activityassistant.service.DashboardService;
import com.aiapp.activityassistant.service.RbacService;
import com.aiapp.activityassistant.service.UserService;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * 单元测试：启动预热任务的 RBAC 缓存、大屏基线与异常隔离。
 */
@ExtendWith(MockitoExtension.class)
class StartupWarmupRunnerTest {

    @Mock
    private UserService userService;
    @Mock
    private RbacService rbacService;
    @Mock
    private DashboardService dashboardService;
    @Mock
    private ActivityMapper activityMapper;

    private StartupWarmupRunner runner;

    @BeforeEach
    void setUp() {
        runner = new StartupWarmupRunner(userService, rbacService, dashboardService, activityMapper);
        for (Class<?> entity : List.of(User.class, Activity.class)) {
            TableInfoHelper.initTableInfo(
                    new MapperBuilderAssistant(new MybatisConfiguration(), ""), entity);
        }
    }

    @Test
    @DisplayName("启动预热会刷新用户 RBAC 缓存并预热活动创建人的大屏概览")
    void warmsRbacAndDashboard() {
        User user = new User();
        user.setId(1L);
        user.setStatus(1);
        when(userService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenReturn(List.of(user));
        Activity first = new Activity();
        first.setId(1L);
        first.setCreatorId(1L);
        Activity second = new Activity();
        second.setId(2L);
        second.setCreatorId(2L);
        Activity third = new Activity();
        third.setId(3L);
        third.setCreatorId(2L);
        when(activityMapper.selectList(any())).thenReturn(List.of(first, second, third));

        runner.run(null);

        verify(rbacService).listRoleCodes(1L);
        verify(rbacService).listPermissionCodes(1L);
        verify(dashboardService).overview(1L);
        verify(dashboardService, times(1)).overview(2L);
        verify(dashboardService, never()).overview(3L);
    }

    @Test
    @DisplayName("预热失败只告警，不影响服务启动")
    void swallowsWarmupFailure() {
        when(userService.list(any(com.baomidou.mybatisplus.core.conditions.Wrapper.class)))
                .thenThrow(new RuntimeException("db down"));

        assertDoesNotThrow(() -> runner.run(null));

        verifyNoInteractions(rbacService, dashboardService, activityMapper);
    }
}
