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

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.model.Job;
import hudson.model.ModelObject;

/**
 * Why a job is disabled, such as the branch it builds having been deleted.
 * The banner that says a job is disabled shows the reasons for it under its title.
 * <p>
 * The display name of a reason is a one-line summary.
 * For more, such as what happens to the job next or a link to the page that disabled it,
 * a reason can have a {@code description.jelly} view, shown under its display name.
 *
 * @see DisabledReasonFactory
 * @since TODO
 */
public abstract class DisabledReason implements ModelObject {

    private final Job<?, ?> job;

    protected DisabledReason(@NonNull Job<?, ?> job) {
        this.job = job;
    }

    /**
     * @return the disabled job
     */
    public @NonNull Job<?, ?> getJob() {
        return job;
    }

    /**
     * @return a one-line summary of why the job is disabled
     */
    @Override
    public abstract @NonNull String getDisplayName();
}
