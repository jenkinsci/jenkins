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

package jenkins.model;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.nullValue;
import static org.hamcrest.Matchers.sameInstance;

import hudson.ExtensionList;
import hudson.model.Descriptor;
import hudson.model.FreeStyleProject;
import hudson.tasks.Builder;
import hudson.tasks.Shell;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;

@WithJenkins
class DescriptorByTypeTest {

    @Test
    void findsDescriptors(JenkinsRule j) {
        assertThat(j.jenkins.getDescriptorByType(Shell.DescriptorImpl.class), instanceOf(Shell.DescriptorImpl.class));
        assertThat(j.jenkins.getDescriptorByType(FreeStyleProject.DescriptorImpl.class),
                sameInstance(ExtensionList.lookupSingleton(FreeStyleProject.DescriptorImpl.class)));
        assertThat(j.jenkins.getDescriptorByType(UnregisteredDescriptor.class), nullValue());
    }

    @Test
    void followsChangesToTheDescriptorList(JenkinsRule j) {
        ExtensionList<Descriptor> descriptors = j.jenkins.getExtensionList(Descriptor.class);
        assertThat(j.jenkins.getDescriptorByType(UnregisteredDescriptor.class), nullValue());

        UnregisteredDescriptor added = new UnregisteredDescriptor();
        descriptors.add(added);
        assertThat(j.jenkins.getDescriptorByType(UnregisteredDescriptor.class), sameInstance(added));

        descriptors.remove(added);
        assertThat(j.jenkins.getDescriptorByType(UnregisteredDescriptor.class), nullValue());
    }

    private static final class UnregisteredDescriptor extends Descriptor<Builder> {
        UnregisteredDescriptor() {
            super(Shell.class);
        }
    }
}
