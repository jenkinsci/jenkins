package hudson.util;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterConfig;
import jakarta.servlet.ServletContext;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class PluginServletFilterTest {

    @Test
    void removeFilterWithoutJenkinsUsesLegacyList() throws Exception {
        Filter filter = mock(Filter.class);
        try (MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)) {
            mockedJenkins.when(Jenkins::getInstanceOrNull).thenReturn(null);

            PluginServletFilter.addFilter(filter);
            assertTrue(PluginServletFilter.hasFilter(filter));

            PluginServletFilter.removeFilter(filter);
            assertFalse(PluginServletFilter.hasFilter(filter));
        }
    }

    @Test
    void removeFilterWhenServletContextAttributeIsMissingFallsBackToLegacyList() throws Exception {
        Filter filter = mock(Filter.class);
        Jenkins jenkins = mock(Jenkins.class);
        ServletContext servletContext = mock(ServletContext.class);
        when(jenkins.getServletContext()).thenReturn(servletContext);

        try (MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)) {
            mockedJenkins.when(Jenkins::getInstanceOrNull).thenReturn(jenkins);

            PluginServletFilter.addFilter(filter);
            assertTrue(PluginServletFilter.hasFilter(filter));

            PluginServletFilter.removeFilter(filter);
            assertFalse(PluginServletFilter.hasFilter(filter));
        }
    }

    @Test
    void removeFilterDoesNotLookupContainerTwice() throws Exception {
        Filter filter = mock(Filter.class);
        FilterConfig filterConfig = mock(FilterConfig.class);
        ServletContext servletContext = mock(ServletContext.class);
        when(filterConfig.getServletContext()).thenReturn(servletContext);

        PluginServletFilter container = new PluginServletFilter();
        container.init(filterConfig);

        Jenkins jenkins = mock(Jenkins.class);
        when(jenkins.getServletContext()).thenReturn(servletContext);

        try (MockedStatic<Jenkins> mockedJenkins = mockStatic(Jenkins.class)) {
            mockedJenkins.when(Jenkins::getInstanceOrNull).thenReturn(jenkins);
            when(servletContext.getAttribute(PluginServletFilter.class.getName())).thenReturn(container);

            PluginServletFilter.addFilter(filter);
            verify(filter).init(filterConfig);
            assertTrue(PluginServletFilter.hasFilter(filter));

            // If removeFilter queries ServletContext more than once and a subsequent lookup returns null,
            // it must still safely remove from the first lookup result instead of throwing NPE.
            when(servletContext.getAttribute(PluginServletFilter.class.getName())).thenReturn(container, (Object) null);
            PluginServletFilter.removeFilter(filter);

            when(servletContext.getAttribute(PluginServletFilter.class.getName())).thenReturn(container);
            assertFalse(PluginServletFilter.hasFilter(filter));
        }
    }
}
