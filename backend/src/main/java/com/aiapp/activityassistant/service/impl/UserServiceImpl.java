package com.aiapp.activityassistant.service.impl;

import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.mapper.UserMapper;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.UserSimpleVO;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import org.springframework.stereotype.Service;

import java.util.List;

/**
 * 业务实现：用户领域的具体逻辑（按用户名/邮箱查询、启用用户列表）。
 */
@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, User> implements UserService {

    /**
     * 按用户名查询用户；用户名唯一，因此限制返回 1 条即可。
     */
    @Override
    public User getByUsername(String username) {
        return getOne(new LambdaQueryWrapper<User>()
                .eq(User::getUsername, username)
                .last("LIMIT 1"));
    }

    /**
     * 按邮箱查询用户；邮箱可为空，空值不应命中任何记录。
     */
    @Override
    public User getByEmail(String email) {
        return getOne(new LambdaQueryWrapper<User>()
                .eq(User::getEmail, email)
                .last("LIMIT 1"));
    }

    /**
     * 查询全部启用用户，供成员选择器使用。
     */
    @Override
    public List<UserSimpleVO> listAll() {
        // 仅返回启用账号，禁用账号不再出现在成员选择器
        return list(new LambdaQueryWrapper<User>()
                .eq(User::getStatus, 1)
                .orderByAsc(User::getId)).stream().map(u -> {
                    UserSimpleVO vo = new UserSimpleVO();
                    vo.setId(u.getId());
                    vo.setUsername(u.getUsername());
                    vo.setNickname(u.getNickname());
                    vo.setStatus(u.getStatus());
                    return vo;
                }).toList();
    }
}
