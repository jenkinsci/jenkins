/*
 * The MIT License
 *
 * Copyright (c) 2026, Tim Jacomb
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

package jenkins.model.dashboard;

import hudson.model.User;
import java.io.IOException;
import java.util.Map;
import jenkins.model.experimentalflags.NewDashboardPageUserExperimentalFlag;
import jenkins.model.experimentalflags.UserExperimentalFlagsProperty;

/**
 * Chooses between the classic dashboard and the new one in tests, whatever the default is.
 */
public final class DashboardFlag {

    private static final String KEY = new NewDashboardPageUserExperimentalFlag().getFlagKey();

    private DashboardFlag() {}

    /**
     * Shows a user the new dashboard, or the classic one.
     */
    public static void forUser(String id, boolean newDashboard) throws IOException {
        User.getById(id, true).addProperty(new UserExperimentalFlagsProperty(Map.of(KEY, String.valueOf(newDashboard))));
    }

    /**
     * Shows anonymous users, and users who did not choose, the new dashboard, until closed.
     */
    public static AutoCloseable byDefault() {
        String property = KEY + ".defaultValue";
        String previous = System.setProperty(property, "true");
        Runnable restore = () -> {
            if (previous == null) {
                System.clearProperty(property);
            } else {
                System.setProperty(property, previous);
            }
        };
        if (!new NewDashboardPageUserExperimentalFlag().getDefaultValue()) {
            restore.run();
            throw new IllegalStateException("the default of the new dashboard flag could not be set");
        }
        return restore::run;
    }
}
