package hudson.model;

import edu.umd.cs.findbugs.annotations.NonNull;
import hudson.Extension;
import hudson.model.userproperty.UserPropertyCategory;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;

/** Relative tab name shared across jobs that offer the same tab. */
@Restricted(NoExternalUse.class)
public final class DefaultJobTabProperty extends UserProperty {
    final String name;

    DefaultJobTabProperty(String name) {
        this.name = name;
    }

    @Extension
    @Restricted(NoExternalUse.class)
    public static final class DescriptorImpl extends UserPropertyDescriptor {
        @Override
        public boolean isEnabled() {
            return false;
        }

        @Override
        public UserProperty newInstance(User user) {
            return null;
        }

        @Override
        public @NonNull UserPropertyCategory getUserPropertyCategory() {
            return UserPropertyCategory.get(UserPropertyCategory.Invisible.class);
        }
    }
}
