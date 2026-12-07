package com.aiapp.activityassistant.service;

import com.aiapp.activityassistant.entity.User;
import com.aiapp.activityassistant.vo.UserSimpleVO;
import com.baomidou.mybatisplus.extension.service.IService;

import java.util.List;

/**
 * 业务接口：用户领域的能力定义。
 *
 * <p>只提供按账号标识精确查询与成员选择器所需的基础能力，
 * 登录、注册等编排逻辑位于 {@link AuthService}，后台管理位于 {@link RbacService}。</p>
 */
public interface UserService extends IService<User> {

    /**
     * 按用户名查询用户。
     */
    User getByUsername(String username);

    /**
     * 按邮箱查询用户。
     */
    User getByEmail(String email);

    /**
     * 查询全部启用用户（成员选择器用，不含密码等敏感字段）。
     */
    List<UserSimpleVO> listAll();
}
