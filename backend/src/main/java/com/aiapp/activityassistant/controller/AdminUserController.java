package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.context.UserContext;
import com.aiapp.activityassistant.common.dto.PageQuery;
import com.aiapp.activityassistant.common.result.PageVO;
import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.AdminUserCreateDTO;
import com.aiapp.activityassistant.dto.ResetPasswordDTO;
import com.aiapp.activityassistant.dto.UserRoleAssignDTO;
import com.aiapp.activityassistant.dto.UserStatusDTO;
import com.aiapp.activityassistant.service.RbacService;
import com.aiapp.activityassistant.vo.UserAdminVO;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.apache.shiro.authz.annotation.RequiresPermissions;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Spring Web 控制器：后台用户管理接口（分页、新建、角色分配、状态、密码）。
 *
 * <p>类级要求 {@code system:user:view} 权限，写操作额外要求 {@code system:user:manage}，
 * 做到「可读」与「可改」分离。所有变更操作都会传入操作人主键用于审计，
 * 并禁止操作人删除或禁用自身账号。</p>
 */
@Tag(name = "后台-用户管理")
@RestController
@RequestMapping("/admin/users")
@RequiredArgsConstructor
@RequiresPermissions("system:user:view")
public class AdminUserController {

    private final RbacService rbacService;

    /**
     * 分页查询用户列表。
     *
     * <p>关键词对用户名、昵称、邮箱做模糊匹配，状态为空时不按状态过滤；
     * 返回结果附带角色信息，便于后台表格展示。</p>
     *
     * @param keyword 搜索关键词，可为空
     * @param status 账号状态过滤条件，可为空
     * @param query 分页参数
     * @return 用户分页结果
     */
    @Operation(summary = "分页查询用户")
    @GetMapping
    public Result<PageVO<UserAdminVO>> page(@RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer status,
            PageQuery query) {
        return Result.success(rbacService.pageUsers(query, keyword, status));
    }

    /**
     * 新建用户。
     *
     * <p>由管理员直接创建，需校验用户名与邮箱唯一性，初始密码以加密后形式存储；
     * 该接口不发送激活邮件，账号创建后即可登录。</p>
     *
     * @param dto 新建用户信息
     * @return 新用户主键
     */
    @Operation(summary = "新建用户")
    @PostMapping
    @RequiresPermissions("system:user:manage")
    public Result<Long> create(@Valid @RequestBody AdminUserCreateDTO dto) {
        return Result.success(rbacService.createUser(dto));
    }

    /**
     * 为指定用户分配角色。
     *
     * <p>以请求体中的角色集合全量替换用户原有角色，传入空集合即清空角色；
     * 操作人主键用于审计与防止自我降权导致无法继续管理。</p>
     *
     * @param id 目标用户主键
     * @param dto 角色主键集合
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "分配用户角色")
    @PutMapping("/{id}/roles")
    @RequiresPermissions("system:user:manage")
    public Result<Void> assignRoles(@PathVariable Long id, @Valid @RequestBody UserRoleAssignDTO dto) {
        rbacService.assignUserRoles(id, dto.getRoleIds(), UserContext.getCurrentUserId());
        return Result.success();
    }

    /**
     * 启用或禁用账号。
     *
     * <p>禁用后该用户无法登录，已登录会话是否立即失效由认证服务决定；禁止禁用当前操作人自身。</p>
     *
     * @param id 目标用户主键
     * @param dto 目标状态
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "启用/禁用账号")
    @PutMapping("/{id}/status")
    @RequiresPermissions("system:user:manage")
    public Result<Void> updateStatus(@PathVariable Long id, @Valid @RequestBody UserStatusDTO dto) {
        rbacService.updateUserStatus(id, dto.getStatus(), UserContext.getCurrentUserId());
        return Result.success();
    }

    /**
     * 重置指定用户密码。
     *
     * <p>由管理员直接设定新密码，无需原密码与验证码；建议提醒用户登录后立即修改。</p>
     *
     * @param id 目标用户主键
     * @param dto 新密码
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "重置密码")
    @PutMapping("/{id}/password")
    @RequiresPermissions("system:user:manage")
    public Result<Void> resetPassword(@PathVariable Long id, @Valid @RequestBody ResetPasswordDTO dto) {
        rbacService.resetPassword(id, dto.getPassword());
        return Result.success();
    }

    /**
     * 删除用户。
     *
     * <p>禁止删除当前操作人自身；已关联活动、任务等业务数据的用户是否允许删除由服务层校验，
     * 通常建议改为禁用而非删除以保留历史数据。</p>
     *
     * @param id 目标用户主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "删除用户")
    @DeleteMapping("/{id}")
    @RequiresPermissions("system:user:manage")
    public Result<Void> delete(@PathVariable Long id) {
        rbacService.deleteUser(id, UserContext.getCurrentUserId());
        return Result.success();
    }
}
