/*
 * The MIT License
 *
 * Copyright (c) 2026, Jenkins project contributors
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

package jenkins.ai;

import hudson.Extension;
import jenkins.model.GlobalConfigurationCategory;
import org.jenkinsci.Symbol;

/**
 * <p>Global configuration of AI features: model providers, credentials for them, limits on what may be sent
 * to a model, and the settings of plugins that call one.</p>
 *
 * <p>Descriptors in this category are shown on the AI page under Manage Jenkins, not on the System page,
 * and Configuration as Code reads and writes them under the top-level {@code ai} key.</p>
 *
 * <p>Plugins add buttons to the app bar of the AI page with a {@link jenkins.model.TransientActionFactory} of
 * {@link AiGlobalConfiguration}. An action with an icon is shown as a button, and its
 * {@link hudson.model.Action#getEvent() event} decides what a click does, such as opening a dialog with
 * {@link jenkins.model.menu.event.DialogEvent}. An action's page is served at {@code /manage/ai/<urlName>}. Actions
 * are created only for users who can see the AI page; an action checks any narrower permission itself, both when it
 * is created and on its page.</p>
 *
 * <p>If a plugin has a single global configuration it should separate its AI settings and its general
 * configuration into different classes.</p>
 *
 * @since TODO
 */
@Extension
@Symbol("ai")
public class AiCategory extends GlobalConfigurationCategory {
    @Override
    public String getShortDescription() {
        return Messages.AiCategory_Description();
    }

    @Override
    public String getDisplayName() {
        return Messages.AiCategory_DisplayName();
    }
}
