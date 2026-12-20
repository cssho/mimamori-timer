package jp.local.timeguard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.util.HashSet;
import java.util.Set;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

public class AppNamesTest {
    /** 言語を足したときに app_names への追加を忘れると、設定画面の保護が外れる。 */
    @Test public void protectionKnowsTheNameInEveryLanguage() throws Exception {
        Set<String> known = new HashSet<>();
        NodeList items = parse(new File("src/main/res/values/app_names.xml"), "item");
        for (int i = 0; i < items.getLength(); i++) known.add(items.item(i).getTextContent());
        Set<String> used = new HashSet<>();
        for (File dir : new File("src/main/res").listFiles()) {
            File f = new File(dir, "strings.xml");
            if (!f.exists()) continue;
            NodeList strings = parse(f, "string");
            for (int i = 0; i < strings.getLength(); i++) {
                Element e = (Element) strings.item(i);
                if (e.getAttribute("name").equals("app_name")) used.add(e.getTextContent());
            }
        }
        assertTrue(used.size() >= 2);
        assertEquals(used, known);
    }

    private static NodeList parse(File f, String tag) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(f).getElementsByTagName(tag);
    }
}
