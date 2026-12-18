package tn.nextrole.career.profile;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;

class CvImportTest {

    @Test
    void aWordFileWithABrokenPartStillGivesItsText() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            zip.putNextEntry(new ZipEntry("word/document.xml"));
            zip.write("""
                    <w:document><w:body><w:p><w:pPr><w:tabs><w:tab w:val="left" w:pos="720"/></w:tabs></w:pPr><w:r><w:t>Le mod\u00e8le utilise le</w:t></w:r>
                    <w:r><w:t xml:space="preserve"> classificateur Random Forest &amp; une ClassifierChain.</w:t></w:r></w:p>
                    <w:tbl><w:tr><w:tc><w:p><w:r><w:t>Configuration PC Gaming : la v\u00e9rification de compatibilit\u00e9 contr\u00f4le le socket.</w:t></w:r></w:p></w:tc></w:tr></w:tbl>
                    </w:body></w:document>""".getBytes(StandardCharsets.UTF_8));
            zip.closeEntry();
        }
        String text = CvImport.textOf(new MockMultipartFile("file", "rapport.docx", null, out.toByteArray()));
        assertThat(text).contains("Le modèle utilise le classificateur Random Forest & une ClassifierChain.\nConfiguration PC Gaming");
        assertThat(CvImport.wordText("pas un zip".getBytes(StandardCharsets.UTF_8))).isNull();
    }
}
