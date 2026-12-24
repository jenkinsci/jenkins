package org.jenkins.ui.icon;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.greaterThanOrEqualTo;
import static org.hamcrest.Matchers.is;
import static org.hamcrest.Matchers.not;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.kohsuke.stapler.StaplerRequest2;

class IconSetTest {

    /**
     * Tests that at least a reasonable high number of icons is there
     */
    @Test
    void testIconSetSize() {
        final Map<String, Icon> coreIcons = IconSet.icons.getCoreIcons();
        assertThat("icons", coreIcons.size(), greaterThanOrEqualTo(350));
    }

    @Test
    void getSymbol() {
        String symbol = IconSet.getSymbol("download", "Title", "Tooltip", "", "class1 class2", "", "id");

        assertThat(symbol, containsString("<span class=\"jenkins-visually-hidden\">Title</span>"));
        assertThat(symbol, containsString("tooltip=\"Tooltip\""));
        assertThat(symbol, containsString("class=\"class1 class2\""));
        assertThat(symbol, containsString("id=\"id\""));
    }

    @Test
    void getSymbol_cachedSymbolDoesntReturnAttributes() {
        IconSet.getSymbol("download", "Title", "Tooltip", "", "class1 class2", "", "id");
        String symbol = IconSet.getSymbol("download", "", "", "", "", "", "");

        assertThat(symbol, not(containsString("<span class=\"jenkins-visually-hidden\">Title</span>")));
        assertThat(symbol, not(containsString("tooltip=\"Tooltip\"")));
        assertThat(symbol, not(containsString("class=\"class1 class2\"")));
        assertThat(symbol, not(containsString("id=\"id\"")));

    }

    @Test
    void getSymbol_cachedSymbolAllowsSettingAllAttributes() {
        IconSet.getSymbol("download", "Title", "Tooltip", "", "class1 class2", "", "id");
        String symbol = IconSet.getSymbol("download", "Title2", "Tooltip2", "", "class3 class4", "", "id2");

        assertThat(symbol, not(containsString("<span class=\"jenkins-visually-hidden\">Title</span>")));
        assertThat(symbol, not(containsString("tooltip=\"Tooltip\"")));
        assertThat(symbol, not(containsString("class=\"class1 class2\"")));
        assertThat(symbol, not(containsString("id=\"id\"")));
        assertThat(symbol, containsString("<span class=\"jenkins-visually-hidden\">Title2</span>"));
        assertThat(symbol, containsString("tooltip=\"Tooltip2\""));
        assertThat(symbol, containsString("class=\"class3 class4\""));
        assertThat(symbol, containsString("id=\"id2\""));
    }

    /**
     * YUI tooltips require that the attribute not be set, otherwise a white rectangle will show on hover
     * TODO: This might be able to be removed when we move away from YUI tooltips to a better solution
     */
    @Test
    void getSymbol_notSettingTooltipDoesntAddTooltipAttribute() {
        String symbol = IconSet.getSymbol("download", "Title", "", "", "class1 class2", "", "id");

        assertThat(symbol, not(containsString("tooltip")));
    }

    @Test
    void renderSymbolOrPlaceholder_fallsBackWithoutActiveRequest() {
        String inline = IconSet.renderSymbolOrPlaceholder(null, "download", "Title", "Tip", "", "cls", "", "id1");
        assertThat(inline, containsString("<svg"));
        assertThat(inline, not(containsString("data-symbol-template")));
        assertThat(inline, containsString("<span class=\"jenkins-visually-hidden\">Title</span>"));
    }

    @Test
    void renderSymbolOrPlaceholder_fallsBackWhenNotEnabled() {
        StaplerRequest2 request = stubRequest();
        String inline = IconSet.renderSymbolOrPlaceholder(request, "download", "", "Tip", "", "cls", "", "");
        assertThat(inline, not(containsString("data-symbol-template")));
        assertThat(inline, containsString("tooltip=\"Tip\""));
        assertThat(IconSet.flushSymbolTemplates(request), is(""));
    }

    @Test
    void renderSymbolOrPlaceholder_deduplicatesAndPreservesInstanceAttributes() {
        StaplerRequest2 request = stubRequest();
        assertThat(IconSet.enableSymbolTemplates(request), is(true));

        String first = IconSet.renderSymbolOrPlaceholder(request, "download", "First", "Tip 1", "", "icon-sm", "", "id-1");
        String second = IconSet.renderSymbolOrPlaceholder(request, "download", "", "Ignored", "<b>HTML</b>", "icon-lg", "", "id-2");

        String templateId = IconSet.toTemplateId("core", "download");
        assertThat(first, equalTo("<span class=\"jenkins-visually-hidden\">First</span><svg data-symbol-template=\"" + templateId + "\" aria-hidden=\"true\" tooltip=\"Tip 1\" id=\"id-1\" class=\"icon-sm\"></svg>"));
        assertThat(second, equalTo("<svg data-symbol-template=\"" + templateId + "\" aria-hidden=\"true\" data-html-tooltip=\"&lt;b&gt;HTML&lt;/b&gt;\" id=\"id-2\" class=\"icon-lg\"></svg>"));

        String flushed = IconSet.flushSymbolTemplates(request);
        int occurrences = flushed.split("<template id=\"" + templateId + "\">", -1).length - 1;
        assertThat(occurrences, is(1));
        assertThat(flushed, not(containsString("tooltip=\"Tip 1\"")));
        assertThat(flushed, not(containsString("data-html-tooltip")));
        assertThat(flushed, not(containsString("id=\"id-1\"")));
        assertThat(flushed, not(containsString("class=\"icon-sm\"")));
        // Cleared after flush
        assertThat(IconSet.flushSymbolTemplates(request), is(""));
    }

    @Test
    void renderSymbolOrPlaceholder_omitsTooltipWhenBlank() {
        StaplerRequest2 request = stubRequest();
        IconSet.enableSymbolTemplates(request);

        String placeholder = IconSet.renderSymbolOrPlaceholder(request, "download", "", "", "", "icon-sm", "", "");
        assertThat(placeholder, not(containsString("tooltip")));
    }

    @Test
    void enableSymbolTemplates_replacesStaleRegistryFromAbortedRender() {
        StaplerRequest2 request = stubRequest();
        assertThat(IconSet.enableSymbolTemplates(request), is(true));
        IconSet.renderSymbolOrPlaceholder(request, "settings", "", "", "", "", "", "");

        // Error-page redispatch calls enableSymbolTemplates again on the same request
        assertThat(IconSet.enableSymbolTemplates(request), is(true));
        IconSet.renderSymbolOrPlaceholder(request, "download", "", "", "", "", "", "");

        String flushed = IconSet.flushSymbolTemplates(request);
        assertThat(flushed, containsString("<template id=\"" + IconSet.toTemplateId("core", "download") + "\">"));
        assertThat(flushed, not(containsString(IconSet.toTemplateId("core", "settings"))));
    }

    @Test
    void clearSymbolTemplates_removesRegistryWithoutFlushing() {
        StaplerRequest2 request = stubRequest();
        IconSet.enableSymbolTemplates(request);
        IconSet.renderSymbolOrPlaceholder(request, "settings", "", "", "", "", "", "");

        IconSet.clearSymbolTemplates(request);

        String inline = IconSet.renderSymbolOrPlaceholder(request, "download", "", "Tip", "", "cls", "", "");
        assertThat(inline, not(containsString("data-symbol-template")));
        assertThat(inline, containsString("tooltip=\"Tip\""));
        assertThat(IconSet.flushSymbolTemplates(request), is(""));
    }

    @Test
    void toTemplateId_preventsCrossNamespaceCollisions() {
        assertThat(IconSet.toTemplateId("a-b", "c"), not(equalTo(IconSet.toTemplateId("a", "b-c"))));
        assertThat(IconSet.toTemplateId("core", "download"), not(equalTo(IconSet.toTemplateId("my-plugin", "download"))));
        assertThat(IconSet.toTemplateId("bad plugin", "a/b"), not(equalTo(IconSet.toTemplateId("bad_plugin", "a_b"))));
    }

    private static StaplerRequest2 stubRequest() {
        Map<String, Object> attrs = new HashMap<>();
        StaplerRequest2 request = mock(StaplerRequest2.class);
        when(request.getAttribute(anyString())).thenAnswer(inv -> attrs.get(inv.getArgument(0)));
        doAnswer(inv -> {
            attrs.put(inv.getArgument(0), inv.getArgument(1));
            return null;
        }).when(request).setAttribute(anyString(), any());
        doAnswer(inv -> {
            attrs.remove(inv.getArgument(0));
            return null;
        }).when(request).removeAttribute(anyString());
        return request;
    }

}
