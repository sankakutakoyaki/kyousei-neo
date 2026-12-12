package com.kyouseipro.neo.template;

import static org.junit.jupiter.api.Assertions.*;
import java.util.*;
import java.util.regex.*;
import org.junit.jupiter.api.Test;
import org.thymeleaf.context.Context;
import org.thymeleaf.spring6.SpringTemplateEngine;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

class MenuFragmentsTest {
    private final SpringTemplateEngine engine;
    MenuFragmentsTest() {
        var resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("templates/");
        resolver.setSuffix(".html");
        engine = new SpringTemplateEngine();
        engine.setTemplateResolver(resolver);
        engine.setLinkBuilder(new org.thymeleaf.linkbuilder.StandardLinkBuilder() {
            @Override protected String computeContextPath(org.thymeleaf.context.IExpressionContext c, String b, Map<String,Object> p) { return ""; }
        });
    }
    private List<String> destinations(String html, String attribute) {
        var result = new ArrayList<String>();
        var matcher = Pattern.compile(attribute + "=\"([^\"]+)\"").matcher(html);
        while (matcher.find()) if (!matcher.group(1).equals("/")) result.add(matcher.group(1));
        return result;
    }
    @Test void sidebarAndCardsUseIdenticalItemsAndKeepTheirNavigationAttributes() {
        for (String menu : List.of("operations", "regist", "business", "management", "setting")) {
            var sidebar = engine.process("fragments/common/menu", Set.of(menu + "Fragment"), new Context());
            var cards = engine.process("fragments/common/menu", Set.of(menu + "Fragment"), new Context(Locale.JAPAN, Map.of("menuCards", true)));
            assertEquals(destinations(sidebar, "data-path"), destinations(cards, "data-link"), menu);
            assertFalse(cards.contains("hamburger-item"), menu);
            assertFalse(sidebar.contains("shortcut-card"), menu);
            assertFalse(cards.contains("data-link=\"/\""), menu);
            assertTrue(cards.contains("type=\"button\""), menu);
            var page = engine.process("fragments/pages/index/" + menu, new Context());
            assertEquals(destinations(sidebar, "data-path"), destinations(page, "data-link"), menu);
        }
    }
    @Test void settingsCardsLinkToPermissions() {
        var cards = engine.process("fragments/common/menu", Set.of("settingFragment"), new Context(Locale.JAPAN, Map.of("menuCards", true)));
        assertEquals(List.of("/permissions"), destinations(cards, "data-link"));

    }
    @Test void securityRulesApplyToBothPresentations() {
        engine.addDialect(new org.thymeleaf.extras.springsecurity6.dialect.SpringSecurityDialect());
        var servlet = new org.springframework.mock.web.MockServletContext();
        var app = new org.springframework.web.context.support.GenericWebApplicationContext(servlet);
        app.registerBean("webSecurityExpressionHandler", org.springframework.security.web.access.expression.DefaultWebSecurityExpressionHandler.class);
        app.refresh();
        servlet.setAttribute(org.springframework.web.context.WebApplicationContext.ROOT_WEB_APPLICATION_CONTEXT_ATTRIBUTE, app);
        try {
            for (String role : List.of("admin", "master", "staff", "office")) {
                var auth = new org.springframework.security.authentication.UsernamePasswordAuthenticationToken("test", "", List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("APPROLE_" + role)));
                org.springframework.security.core.context.SecurityContextHolder.getContext().setAuthentication(auth);
                for (boolean cards : List.of(false, true)) {
                    var request = new org.springframework.mock.web.MockHttpServletRequest(servlet);
                    var response = new org.springframework.mock.web.MockHttpServletResponse();
                    var exchange = org.thymeleaf.web.servlet.JakartaServletWebApplication.buildApplication(servlet).buildExchange(request, response);
                    var context = new org.thymeleaf.context.WebContext(exchange, Locale.JAPAN, Map.of("menuCards", cards));
                    context.setVariable("thymeleafRequestContext", new org.thymeleaf.spring6.context.webmvc.SpringWebMvcThymeleafRequestContext(new org.springframework.web.servlet.support.RequestContext(request, response, servlet, new HashMap<>()), request));
                    var setting = engine.process("fragments/common/menu", Set.of("settingFragment"), context);
                    assertEquals(role.equals("admin"), setting.contains("/permissions"), role);
                    var management = engine.process("fragments/common/menu", Set.of("managementFragment"), context);
                    assertEquals(!role.equals("office"), management.contains("/timeworks"), role);
                    assertEquals(!role.equals("office"), management.contains("/employeeshifts"), role);
                }
            }
        } finally {
            org.springframework.security.core.context.SecurityContextHolder.clearContext();
            app.close();
        }
    }

}
