package jenkins.model.InterruptedBuildAction

import jenkins.model.experimentalflags.NewBuildPageUserExperimentalFlag

def t = namespace(lib.JenkinsTagLib.class)

// The new build page shows these in InterruptionDetail
if (!new NewBuildPageUserExperimentalFlag().flagValue) {
    t.summary(icon:"symbol-close-circle") {
        my.causes.each { c ->
            p { include(c,"summary") }
        }
    }
}
