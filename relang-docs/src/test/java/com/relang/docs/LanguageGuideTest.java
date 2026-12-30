package com.relang.docs;

import org.junit.jupiter.api.Test;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.xpath.XPathFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

class LanguageGuideTest {
    @Test
    void guideListsItsChaptersInReadingOrderWithRunnableExamples() throws Exception {
        var factory = DocumentBuilderFactory.newInstance();
        factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        var tree = factory.newDocumentBuilder().parse(Path.of("rl.tree").toFile());
        var chapters = XPathFactory.newInstance().newXPath().evaluateExpression(
                "/instance-profile/toc-element[@toc-title='Reference']"
                        + "/toc-element[@topic='reference-language-syntax.md']//toc-element/@topic",
                tree, javax.xml.xpath.XPathNodes.class);
        var topics = Path.of("topics");
        var names = new ArrayList<String>();
        for (var chapter : chapters) {
            var name = chapter.getNodeValue();
            names.add(name);
            assertTrue(Files.readString(topics.resolve(name)).lines().anyMatch(line -> DocumentationTest.INCLUDE.matcher(line.strip()).matches()),
                    name + " needs a runnable ReLang example");
        }
        assertFalse(names.isEmpty(), "Missing Language Guide chapters under Reference");
        var guide = Files.readString(topics.resolve("reference-language-syntax.md"));
        var links = Pattern.compile("(?m)^- \\[[^]]+\\]\\(([^)]+\\.md)\\)").matcher(guide);
        assertEquals(names, links.results().map(link -> link.group(1)).toList(),
                "Keep the Language Guide index and rl.tree in sync");
    }
}
