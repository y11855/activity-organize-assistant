package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.service.UserService;
import com.aiapp.activityassistant.vo.UserSimpleVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Spring Web 控制器：用户接口（成员选择器所需的启用用户列表）。
 *
 * <p>仅返回启用状态的用户精简信息（主键、昵称等），用于任务分工、物料领取等场景
 * 挑选成员；不含手机号、邮箱等敏感字段，登录态由统一拦截器保证。</p>
 */
@Tag(name = "用户")
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final UserService userService;

    /**
     * 获取全部启用用户。
     *
     * <p>结果不启用分页，仅在成员选择器中一次性加载；已禁用用户不会出现在列表中。</p>
     *
     * @return 用户精简信息列表
     */
    @Operation(summary = "获取全部启用用户（成员选择器用）")
    @GetMapping
    public Result<List<UserSimpleVO>> listAll() {
        return Result.success(userService.listAll());
    }
}
