package com.aiapp.activityassistant.controller;

import com.aiapp.activityassistant.common.result.Result;
import com.aiapp.activityassistant.dto.RolePermissionAssignDTO;
import com.aiapp.activityassistant.dto.RoleSaveDTO;
import com.aiapp.activityassistant.service.RbacService;
import com.aiapp.activityassistant.vo.PermissionVO;
import com.aiapp.activityassistant.vo.RoleVO;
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
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Spring Web 控制器：后台角色与权限管理接口。
 *
 * <p>类级要求 {@code system:role:view} 权限，增删改操作额外要求 {@code system:role:manage}。
 * 角色编码是权限判定的依据，创建后不可修改；角色权限采用全量替换方式保存，
 * 避免增量操作产生难以排查的权限残留。</p>
 */
@Tag(name = "后台-角色权限")
@RestController
@RequestMapping("/admin")
@RequiredArgsConstructor
@RequiresPermissions("system:role:view")
public class AdminRoleController {

    private final RbacService rbacService;

    /**
     * 查询角色列表。
     *
     * <p>同时返回每个角色已分配的权限编码与关联用户数，用于角色管理页一次性渲染。</p>
     *
     * @return 角色视图对象列表
     */
    @Operation(summary = "角色列表（含权限与用户数）")
    @GetMapping("/roles")
    public Result<List<RoleVO>> roles() {
        return Result.success(rbacService.listRoles());
    }

    /**
     * 查询系统全部权限项。
     *
     * <p>用于角色授权页的权限树渲染，权限项由代码侧的权限定义汇总而来，不支持运行时新增。</p>
     *
     * @return 权限视图对象列表
     */
    @Operation(summary = "全部权限项")
    @GetMapping("/permissions")
    public Result<List<PermissionVO>> permissions() {
        return Result.success(rbacService.listPermissions());
    }

    /**
     * 新建角色。
     *
     * <p>角色编码需全局唯一且创建后不可变更，权限在创建后通过授权接口单独分配。</p>
     *
     * @param dto 角色基本信息
     * @return 新角色主键
     */
    @Operation(summary = "新建角色")
    @PostMapping("/roles")
    @RequiresPermissions("system:role:manage")
    public Result<Long> create(@Valid @RequestBody RoleSaveDTO dto) {
        return Result.success(rbacService.createRole(dto));
    }

    /**
     * 修改角色名称与说明。
     *
     * <p>仅允许修改展示信息，角色编码保持不变；已被用户使用的角色仍可改名，
     * 不影响既有授权关系。</p>
     *
     * @param id 角色主键
     * @param dto 角色信息
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "修改角色名称/说明（编码不可改）")
    @PutMapping("/roles/{id}")
    @RequiresPermissions("system:role:manage")
    public Result<Void> update(@PathVariable Long id, @Valid @RequestBody RoleSaveDTO dto) {
        rbacService.updateRole(id, dto);
        return Result.success();
    }

    /**
     * 删除角色。
     *
     * <p>内置角色或仍关联用户的角色是否允许删除由服务层限制，删除后该角色的授权记录一并清理。</p>
     *
     * @param id 角色主键
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "删除角色")
    @DeleteMapping("/roles/{id}")
    @RequiresPermissions("system:role:manage")
    public Result<Void> delete(@PathVariable Long id) {
        rbacService.deleteRole(id);
        return Result.success();
    }

    /**
     * 为角色分配权限。
     *
     * <p>以请求体中的权限编码集合全量替换角色原有权限，传入空集合即清空；
     * 变更后是否立即影响在线用户由权限缓存策略决定，必要时需用户重新登录。</p>
     *
     * @param id 角色主键
     * @param dto 权限编码集合
     * @return 无业务数据的成功结果
     */
    @Operation(summary = "分配角色权限（全量替换）")
    @PutMapping("/roles/{id}/permissions")
    @RequiresPermissions("system:role:manage")
    public Result<Void> assignPermissions(@PathVariable Long id,
            @Valid @RequestBody RolePermissionAssignDTO dto) {
        rbacService.assignPermissions(id, dto.getPermissionCodes());
        return Result.success();
    }
}
