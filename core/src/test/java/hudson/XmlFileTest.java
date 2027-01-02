package hudson;

import static org.hamcrest.MatcherAssert.assertThat;
import static org.hamcrest.Matchers.instanceOf;
import static org.hamcrest.Matchers.is;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.thoughtworks.xstream.converters.ConversionException;
import com.thoughtworks.xstream.io.StreamException;
import hudson.model.Node;
import hudson.util.RobustReflectionConverter;
import hudson.util.XStream2;
import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.Objects;
import jenkins.model.Jenkins;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.jvnet.hudson.test.Issue;

class XmlFileTest {

    @Test
    void canReadXml1_0Test() throws IOException, URISyntaxException {
        URL configUrl = Objects.requireNonNull(getClass().getResource("/hudson/config_1_0.xml"),
                "Missing test resource /hudson/config_1_0.xml");
        XStream2  xs = new XStream2();
        xs.alias("hudson", Jenkins.class);

        XmlFile xmlFile =  new XmlFile(xs, new File(configUrl.toURI()));
        assertThat(xmlFile.exists(), is(true));

        Node n = (Node) xmlFile.read();
        assertThat(n.getNumExecutors(), is(2));
        assertThat(n.getMode().toString(), is("NORMAL"));
    }

    @Test
    void xml1_0_withSpecialCharsShouldFail() throws URISyntaxException {
        URL configUrl = Objects.requireNonNull(getClass().getResource("/hudson/config_1_0_with_special_chars.xml"),
                "Missing test resource /hudson/config_1_0_with_special_chars.xml");
        XStream2  xs = new XStream2();
        xs.alias("hudson", Jenkins.class);

        XmlFile xmlFile =  new XmlFile(xs, new File(configUrl.toURI()));
        assertThat(xmlFile.exists(), is(true));

        IOException e = assertThrows(IOException.class, xmlFile::read);
        assertThat(e.getCause(), instanceOf(ConversionException.class));
        ConversionException ce = (ConversionException) e.getCause();
        assertThat(ce.get("cause-exception"), is(StreamException.class.getName()));
        assertThat(ce.get("class"), is(Jenkins.class.getName()));
        assertThat(ce.get("required-type"), is(Jenkins.class.getName()));
        assertThat(ce.get("converter-type"), is(RobustReflectionConverter.class.getName()));
        assertThat(ce.get("path"), is("/hudson/label"));
        assertThat(ce.get("line number"), is("7"));
    }

    @Test
    void canReadXml1_1Test() throws IOException, URISyntaxException {
        URL configUrl = Objects.requireNonNull(getClass().getResource("/hudson/config_1_1.xml"),
                "Missing test resource /hudson/config_1_1.xml");
        XStream2  xs = new XStream2();
        xs.alias("hudson", Jenkins.class);

        XmlFile xmlFile =  new XmlFile(xs, new File(configUrl.toURI()));
        assertThat(xmlFile.exists(), is(true));

        Node n = (Node) xmlFile.read();
        assertThat(n.getNumExecutors(), is(2));
        assertThat(n.getMode().toString(), is("NORMAL"));
    }

    @Test
    void canReadXmlWithControlCharsTest() throws IOException, URISyntaxException {
        URL configUrl = Objects.requireNonNull(getClass().getResource("/hudson/config_1_1_with_special_chars.xml"),
                "Missing test resource /hudson/config_1_1_with_special_chars.xml");
        XStream2  xs = new XStream2();
        xs.alias("hudson", Jenkins.class);

        XmlFile xmlFile =  new XmlFile(xs, new File(configUrl.toURI()));
        assertThat(xmlFile.exists(), is(true));

        Node n = (Node) xmlFile.read();
        assertThat(n.getNumExecutors(), is(2));
        assertThat(n.getMode().toString(), is("NORMAL"));
        assertThat(n.getLabelString(), is("LESS_TERMCAP_mb=\u001B[01;31m"));
    }

    @Issue("JENKINS-73821")
    @Test
    void textIsKeptWhenWrittenAndRead(@TempDir File dir) throws IOException {
        XStream2 xs = new XStream2();
        File file = new File(dir, "test.xml");
        XmlFile xmlFile = new XmlFile(xs, file);
        // Move two lines across the end of the buffer of the parser.
        for (int padding = 0; padding < 34; padding++) {
            String text = "x".repeat(padding) + "echo ${hosts[0]}\n".repeat(1000);
            xmlFile.write(text);
            assertThat(xmlFile.read(), is(text));
            assertThat(xs.fromXML(xmlFile.asString()), is(text));
            assertThat(xs.fromXML(file), is(text));
            assertThat(xs.fromXML(file.toURI().toURL()), is(text));
        }
    }
}
