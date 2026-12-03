package tw.com.investlife

import org.junit.Assert.assertEquals
import org.junit.Test
import tw.com.investlife.domain.ocr.OcrLineRowClusterer
import tw.com.investlife.domain.ocr.OcrTextBox

class OcrLineRowClustererTest {

    @Test
    fun clusterIntoRows_groupsSameRowWithJitterAndSortsColumnsLeftToRight() {
        val boxes = listOf(
            // 第二列故意亂序（先給右側股價與股數，再給左側代號，且 Y 軸有 ±6px 偏移）
            OcrTextBox(text = "1,045.00", left = 420, top = 198, right = 540, bottom = 228),
            OcrTextBox(text = "0050", left = 40, top = 120, right = 110, bottom = 150),
            OcrTextBox(text = "1,000股", left = 260, top = 205, right = 360, bottom = 233),
            OcrTextBox(text = "  現買  ", left = 180, top = 123, right = 235, bottom = 151),
            OcrTextBox(text = "2330 台積電", left = 42, top = 200, right = 190, bottom = 229),
            OcrTextBox(text = "192.50", left = 420, top = 119, right = 520, bottom = 148),
            // 空白文字框應被過濾
            OcrTextBox(text = "   ", left = 600, top = 120, right = 650, bottom = 150),
        )

        val rows = OcrLineRowClusterer.clusterIntoRows(boxes)

        assertEquals(
            listOf(
                "0050  現買  192.50",
                "2330 台積電  1,000股  1,045.00",
            ),
            rows,
        )
    }

    @Test
    fun clusterToText_handlesEmptyInputAndSeparatesDistinctRowsByNewline() {
        assertEquals("", OcrLineRowClusterer.clusterToText(emptyList()))

        val boxes = listOf(
            OcrTextBox(text = "總計", left = 20, top = 300, right = 80, bottom = 330),
            OcrTextBox(text = "標題列", left = 20, top = 40, right = 100, bottom = 70),
            OcrTextBox(text = "141,950", left = 380, top = 302, right = 480, bottom = 332),
        )

        assertEquals(
            "標題列\n總計  141,950",
            OcrLineRowClusterer.clusterToText(boxes),
        )
    }
}
