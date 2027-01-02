package hudson.cli;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.withSettings;

import hudson.model.Run;
import hudson.model.User;
import hudson.scm.ChangeLogSet;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import jenkins.scm.RunWithSCM;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class ListChangesCommandTest {

    private ListChangesCommand command;
    private ByteArrayOutputStream stdout;

    @BeforeEach
    void setUp() {
        command = new ListChangesCommand();
        stdout = new ByteArrayOutputStream();
        command.stdout = new PrintStream(stdout, false, UTF_8);
        command.format = ListChangesCommand.Format.CSV;
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void csvEscapesDoubleQuotesAccordingToRfc4180() throws Exception {
        ChangeLogSet.Entry entry = mock(ChangeLogSet.Entry.class);
        User author = mock(User.class);
        when(author.getId()).thenReturn("alice");
        when(entry.getAuthor()).thenReturn(author);
        when(entry.getMsg()).thenReturn("Fix \"retry\", then continue");

        ChangeLogSet changeLogSet = mock(ChangeLogSet.class);
        when(changeLogSet.iterator()).thenReturn(List.of(entry).iterator());

        Run<?, ?> build = mock(Run.class, withSettings().extraInterfaces(RunWithSCM.class));
        when(((RunWithSCM) build).getChangeSets()).thenReturn(List.of(changeLogSet));

        assertEquals(0, command.act(List.of(build)));
        assertEquals(
                "\"alice\",\"Fix \"\"retry\"\", then continue\"" + System.lineSeparator(),
                stdout.toString(UTF_8));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void csvEscapesDoubleQuotesInAuthorIdAndHandlesNull() throws Exception {
        ChangeLogSet.Entry entry = mock(ChangeLogSet.Entry.class);
        User author = mock(User.class);
        when(author.getId()).thenReturn("a\"b");
        when(entry.getAuthor()).thenReturn(author);
        when(entry.getMsg()).thenReturn(null);

        ChangeLogSet changeLogSet = mock(ChangeLogSet.class);
        when(changeLogSet.iterator()).thenReturn(List.of(entry).iterator());

        Run<?, ?> build = mock(Run.class, withSettings().extraInterfaces(RunWithSCM.class));
        when(((RunWithSCM) build).getChangeSets()).thenReturn(List.of(changeLogSet));

        assertEquals(0, command.act(List.of(build)));
        assertEquals(
                "\"a\"\"b\",\"\"" + System.lineSeparator(),
                stdout.toString(UTF_8));
    }
}
