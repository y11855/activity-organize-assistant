package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.UserMapper;
import com.aiapp.activityassistant.vo.UserSimpleVO;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 单元测试：用户查询与启用用户列表。
 */
@ExtendWith(MockitoExtension.class)
class UserServiceImplTest {

    @Mock
    private UserMapper userMapper;

    private UserServiceImpl service;

    @BeforeEach
    void setUp() {
        service = new UserServiceImpl();
        ReflectionTestUtils.setField(service, "baseMapper", userMapper);
        TableInfoHelper.initTableInfo(
                new MapperBuilderAssistant(new MybatisConfiguration(), ""), User.class);
    }

    @Test
    @DisplayName("按用户名与邮箱查询委托 Mapper 单条查询")
    void getByUsernameAndEmail() {
        User user = user(1L, "admin", "管理员");
        when(userMapper.selectOne(any(), eq(true))).thenReturn(user);

        assertSame(user, service.getByUsername("admin"));
        assertSame(user, service.getByEmail("admin@example.com"));
        verify(userMapper, org.mockito.Mockito.times(2)).selectOne(any(), eq(true));
    }

    @Test
    @DisplayName("启用用户列表映射为精简 VO 并过滤禁用账号（由查询条件保证）")
    void listAllMapsEnabledUsers() {
        User user = user(1L, "admin", "管理员");
        when(userMapper.selectList(any())).thenReturn(List.of(user));

        List<UserSimpleVO> list = service.listAll();

        assertEquals(1, list.size());
        assertEquals(1L, list.get(0).getId());
        assertEquals("admin", list.get(0).getUsername());
        assertEquals("管理员", list.get(0).getNickname());
        assertEquals(1, list.get(0).getStatus());
    }

    private User user(Long id, String username, String nickname) {
        User user = new User();
        user.setId(id);
        user.setUsername(username);
        user.setNickname(nickname);
        user.setStatus(1);
        return user;
    }
}
