package com.aiapp.activityassistant.config;

import com.aiapp.activityassistant.config.shiro.BearerTokenFilter;
import com.aiapp.activityassistant.config.shiro.UserRealm;
import com.aiapp.activityassistant.service.RbacService;
import com.aiapp.activityassistant.service.TokenService;
import com.aiapp.activityassistant.service.UserService;
import org.apache.shiro.mgt.DefaultSessionStorageEvaluator;
import org.apache.shiro.mgt.DefaultSubjectDAO;
import org.apache.shiro.mgt.SecurityManager;
import org.apache.shiro.spring.security.interceptor.AuthorizationAttributeSourceAdvisor;
import org.apache.shiro.spring.web.ShiroFilterFactoryBean;
import org.apache.shiro.web.mgt.DefaultWebSecurityManager;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.aop.framework.autoproxy.DefaultAdvisorAutoProxyCreator;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;

/**
 * 单元测试：Shiro 无状态配置、白名单过滤器链与注解鉴权装配。
 */
@ExtendWith(MockitoExtension.class)
class ShiroConfigTest {

    @Mock
    private TokenService tokenService;
    @Mock
    private UserService userService;
    @Mock
    private RbacService rbacService;

    private final ShiroConfig config = new ShiroConfig();

    @Test
    @DisplayName("Realm 关闭自带缓存，权限缓存交给 Redis")
    void userRealmDisablesCaching() {
        UserRealm realm = config.userRealm(tokenService, userService, rbacService);

        assertFalse(realm.isCachingEnabled());
    }

    @Test
    @DisplayName("安全管理器注册 Realm 并关闭 Session 存储")
    void securityManagerDisablesSessionStorage() {
        UserRealm realm = config.userRealm(tokenService, userService, rbacService);

        DefaultWebSecurityManager securityManager = config.securityManager(realm);

        DefaultSubjectDAO subjectDAO = (DefaultSubjectDAO) securityManager.getSubjectDAO();
        DefaultSessionStorageEvaluator evaluator =
                (DefaultSessionStorageEvaluator) subjectDAO.getSessionStorageEvaluator();
        assertFalse(evaluator.isSessionStorageEnabled());
    }

    @Test
    @DisplayName("过滤器链白名单在 /** 之前，且注册 bearer 过滤器")
    void filterChainRegistersWhitelistAndBearer() {
        DefaultWebSecurityManager securityManager = mock(DefaultWebSecurityManager.class);

        ShiroFilterFactoryBean factory = config.shiroFilterFactoryBean(securityManager);

        assertSame(securityManager, factory.getSecurityManager());
        Map<String, String> chain = factory.getFilterChainDefinitionMap();
        assertEquals("anon", chain.get("/auth/login"));
        assertEquals("anon", chain.get("/uploads/**"));
        assertEquals("anon", chain.get("/ws/**"));
        assertEquals("noSessionCreation,bearer", chain.get("/**"));
        assertTrue(factory.getFilters().get("bearer") instanceof BearerTokenFilter);
    }

    @Test
    @DisplayName("注解鉴权 Advisor 与 CGLIB 代理创建器正确装配")
    void advisorAndProxyCreatorAreConfigured() {
        SecurityManager securityManager = mock(SecurityManager.class);

        AuthorizationAttributeSourceAdvisor advisor =
                config.authorizationAttributeSourceAdvisor(securityManager);
        DefaultAdvisorAutoProxyCreator creator = ShiroConfig.defaultAdvisorAutoProxyCreator();

        assertSame(securityManager, advisor.getSecurityManager());
        assertTrue(creator.isProxyTargetClass());
    }
}
