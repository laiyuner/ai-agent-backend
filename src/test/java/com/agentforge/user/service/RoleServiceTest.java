package com.agentforge.user.service;

import com.agentforge.common.BusinessException;
import com.agentforge.common.ErrorCode;
import com.agentforge.user.entity.Permission;
import com.agentforge.user.entity.Role;
import com.agentforge.user.mapper.PermissionMapper;
import com.agentforge.user.mapper.RoleMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * RoleService 单元测试。
 *
 * <p>覆盖场景：
 * <ul>
 *   <li>listRoles：正常返回角色列表</li>
 *   <li>listPermissionsByRoleId：正常返回权限列表</li>
 *   <li>listPermissionsByRoleId：角色不存在时抛 ROLE_NOT_FOUND</li>
 * </ul>
 */
@ExtendWith(MockitoExtension.class)
@DisplayName("RoleService 单元测试")
class RoleServiceTest {

    @Mock
    private RoleMapper roleMapper;

    @Mock
    private PermissionMapper permissionMapper;

    @InjectMocks
    private RoleService roleService;

    @Test
    @DisplayName("listRoles：正常返回角色列表")
    void listRoles_shouldReturnAllRoles() {
        // given
        Role admin = new Role();
        admin.setId(1L);
        admin.setName("ADMIN");
        Role developer = new Role();
        developer.setId(2L);
        developer.setName("DEVELOPER");
        when(roleMapper.findAll()).thenReturn(List.of(admin, developer));

        // when
        List<Role> roles = roleService.listRoles();

        // then
        assertEquals(2, roles.size());
        assertEquals("ADMIN", roles.get(0).getName());
        verify(roleMapper, times(1)).findAll();
    }

    @Test
    @DisplayName("listPermissionsByRoleId：正常返回权限列表")
    void listPermissionsByRoleId_shouldReturnPermissions() {
        // given
        Long roleId = 1L;
        Role role = new Role();
        role.setId(roleId);
        role.setName("ADMIN");
        when(roleMapper.findById(roleId)).thenReturn(role);

        Permission perm = new Permission();
        perm.setCode("user:read");
        when(permissionMapper.findByRoleIds(List.of(roleId))).thenReturn(List.of(perm));

        // when
        List<Permission> permissions = roleService.listPermissionsByRoleId(roleId);

        // then
        assertEquals(1, permissions.size());
        assertEquals("user:read", permissions.get(0).getCode());
        verify(roleMapper, times(1)).findById(roleId);
        verify(permissionMapper, times(1)).findByRoleIds(anyList());
    }

    @Test
    @DisplayName("listPermissionsByRoleId：角色不存在时抛 ROLE_NOT_FOUND")
    void listPermissionsByRoleId_roleNotFound_shouldThrow() {
        // given
        Long roleId = 999L;
        when(roleMapper.findById(roleId)).thenReturn(null);

        // when & then
        BusinessException ex = assertThrows(BusinessException.class,
                () -> roleService.listPermissionsByRoleId(roleId));
        assertEquals(ErrorCode.ROLE_NOT_FOUND, ex.getErrorCode());
        verify(permissionMapper, never()).findByRoleIds(anyList());
    }

    @Test
    @DisplayName("listPermissionsByRoleId：角色无权限时返回空列表")
    void listPermissionsByRoleId_noPermissions_shouldReturnEmptyList() {
        // given
        Long roleId = 3L;
        Role role = new Role();
        role.setId(roleId);
        when(roleMapper.findById(roleId)).thenReturn(role);
        when(permissionMapper.findByRoleIds(List.of(roleId))).thenReturn(Collections.emptyList());

        // when
        List<Permission> permissions = roleService.listPermissionsByRoleId(roleId);

        // then
        assertTrue(permissions.isEmpty());
    }
}
