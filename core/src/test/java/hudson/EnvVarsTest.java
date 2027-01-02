/*
 * The MIT License
 *
 * Copyright (c) 2004-2009, Sun Microsystems, Inc., Kohsuke Kawaguchi
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be included in
 * all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
 * LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
 * OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN
 * THE SOFTWARE.
 */

package hudson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.EnvVars.OverrideOrderCalculator;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/**
 * @author Kohsuke Kawaguchi
 */
class EnvVarsTest {

    @Test
    void caseInsensitive() {
        EnvVars ev = new EnvVars(Map.of("Path", "A:B:C"));
        assertTrue(ev.containsKey("PATH"));
        assertEquals("A:B:C", ev.get("PATH"));
    }

    @Test
    void overrideExpandingAll() {
        EnvVars env = new EnvVars();
        env.put("PATH", "orig");
        env.put("A", "Value1");

        EnvVars overrides = new EnvVars();
        overrides.put("PATH", "append" + Platform.current().pathSeparator + "${PATH}");
        overrides.put("B", "${A}Value2");
        overrides.put("C", "${B}${D}");
        overrides.put("D", "${E}");
        overrides.put("E", "Value3");
        overrides.put("PATH+TEST", "another");

        env.overrideExpandingAll(overrides);

        assertEquals("Value1Value2Value3", env.get("C"));
        assertEquals("another" + Platform.current().pathSeparator + "append" + Platform.current().pathSeparator + "orig", env.get("PATH"));
    }

    @Test
    void overrideOrderCalculatorSimple() {
        EnvVars env = new EnvVars();
        EnvVars overrides = new EnvVars();
        overrides.put("A", "NoReference");
        overrides.put("A+B", "NoReference");
        overrides.put("B", "Refer1${A}");
        overrides.put("C", "Refer2${B}");
        overrides.put("D", "Refer3${B}${Nosuch}");

        OverrideOrderCalculator calc = new OverrideOrderCalculator(env, overrides);

        List<String> order = calc.getOrderedVariableNames();
        assertEquals(Arrays.asList("A", "B", "C", "D", "A+B"), order);
    }

    @Test
    void overrideOrderCalculatorInOrder() {
        EnvVars env = new EnvVars();
        EnvVars overrides = new EnvVars();
        overrides.put("A", "NoReference");
        overrides.put("B", "${A}");
        overrides.put("C", "${B}");
        overrides.put("D", "${E}");
        overrides.put("E", "${C}");

        OverrideOrderCalculator calc = new OverrideOrderCalculator(env, overrides);
        List<String> order = calc.getOrderedVariableNames();
        assertEquals(Arrays.asList("A", "B", "C", "E", "D"), order);
    }

    @Test
    void overrideOrderCalculatorMultiple() {
        EnvVars env = new EnvVars();
        EnvVars overrides = new EnvVars();
        overrides.put("A", "Noreference");
        overrides.put("B", "${A}");
        overrides.put("C", "${A}${B}");

        OverrideOrderCalculator calc = new OverrideOrderCalculator(env, overrides);
        List<String> order = calc.getOrderedVariableNames();
        assertEquals(Arrays.asList("A", "B", "C"), order);
    }

    @Test
    void overrideOrderCalculatorSelfReference() {
        EnvVars env = new EnvVars();
        EnvVars overrides = new EnvVars();
        overrides.put("PATH", "some;${PATH}");

        OverrideOrderCalculator calc = new OverrideOrderCalculator(env, overrides);
        List<String> order = calc.getOrderedVariableNames();
        assertEquals(List.of("PATH"), order);
    }

    @Test
    void overrideOrderCalculatorCyclic() {
        EnvVars env = new EnvVars();
        env.put("C", "Existing");
        EnvVars overrides = new EnvVars();
        overrides.put("A", "${B}");
        overrides.put("B", "${C}"); // This will be ignored.
        overrides.put("C", "${A}");

        overrides.put("D", "${C}${E}");
        overrides.put("E", "${C}${D}");

        OverrideOrderCalculator calc = new OverrideOrderCalculator(env, overrides);
        List<String> order = calc.getOrderedVariableNames();
        assertEquals(Arrays.asList("B", "A", "C"), order.subList(0, 3));
        assertThat(new HashSet<>(order.subList(3, order.size())), containsInAnyOrder("E", "D"));
    }

    @Test
    void putIfNotNull() {
        EnvVars env = new EnvVars();
        env.putIfNotNull("foo", null);
        assertTrue(env.isEmpty());
        env.putIfNotNull("foo", "bar");
        assertFalse(env.isEmpty());
    }

    @Test
    void putAllNonNull() {
        EnvVars env = new EnvVars();
        TreeMap<String, String> map = new TreeMap<>();
        map.put("A", "a");
        map.put("B", null);
        TreeMap<String, String> filteredMap = new TreeMap<>();
        filteredMap.put("A", "a");
        env.putAllNonNull(map);
        assertEquals(filteredMap, env);
    }

    @Test
    void expandNested() {
        EnvVars env = new EnvVars();
        env.put("INNER", "Foo");
        env.put("OUTER", "$INNER/Bar");
        assertEquals("Foo/Bar", env.expand("${OUTER}"));
    }

    @Test
    void expandSelfReference() {
        EnvVars env = new EnvVars();
        env.put("A", "$A");
        assertEquals("$A", env.expand("${A}"));
    }

    @Test
    void expandCycle() {
        EnvVars env = new EnvVars();
        env.put("A", "$B");
        env.put("B", "$A");
        assertEquals("$B", env.expand("${A}"));
    }

    @Test
    void expandExponentialSelfReference() {
        EnvVars env = new EnvVars();
        env.put("A", "$A$A");
        String expanded = env.expand("${A}");
        assertTrue(expanded.length() <= 1_000_000);
        assertTrue(expanded.startsWith("$A"));
    }

    @Test
    void expandLinearSelfReference() {
        EnvVars env = new EnvVars();
        env.put("A", "$A/foo");
        String expanded = env.expand("${A}");
        assertTrue(expanded.length() <= 1_000);
        assertTrue(expanded.startsWith("$A"));
        assertTrue(expanded.endsWith("/foo"));
    }

    @Test
    void expandIterationCap() {
        EnvVars env = new EnvVars();
        env.put("V0", "value");
        for (int i = 1; i <= 150; i++) {
            env.put("V" + i, "$V" + (i - 1));
        }
        assertEquals("$V50", env.expand("${V150}"));
    }

    @Test
    void expandLengthCapOnlyLimitsRepeatedExpansion() {
        EnvVars env = new EnvVars();
        String longValue = "x".repeat(1_000_001);
        env.put("A", "$B");
        env.put("B", longValue);
        assertEquals(longValue, env.expand("${B}"));
        assertEquals("$B", env.expand("${A}"));
    }

    @Test
    void expandEscapedDollarOnlyOnFirstPass() {
        EnvVars env = new EnvVars();
        assertEquals("$", env.expand("$$"));
        assertEquals("$$", env.expand("$$$$"));
    }

    @Test
    void expandNestedEscapedDollarPreserved() {
        EnvVars env = new EnvVars();
        env.put("OUTER", "$$");
        assertEquals("$$", env.expand("${OUTER}"));
    }

    @Test
    void expandNestedWithEscapedDollar() {
        EnvVars env = new EnvVars();
        env.put("INNER", "Foo");
        env.put("OUTER", "$$/$INNER");
        assertEquals("$$/Foo", env.expand("${OUTER}"));
    }

    @Test
    void expandUndefined() {
        EnvVars env = new EnvVars();
        assertEquals("${UNDEFINED}", env.expand("${UNDEFINED}"));
    }
}
