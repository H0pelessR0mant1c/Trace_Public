package app.trace.data

import app.trace.insert.InsertMethod
import app.trace.insert.Insertion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrainingExamplesTest {
    private fun ins(before: String, text: String, after: String) =
        Insertion(InsertMethod.SET_TEXT, "app", null, before.length, text, before + text + after)

    @Test fun dictatedPartAfterEdit() {
        val i = ins("Hi Rae. ", "I'll be there at for.", " Thanks")
        assertEquals("I'll be there at four.", TrainingExamples.dictatedPart(i, "Hi Rae. I'll be there at four. Thanks"))
    }
    @Test fun dictatedPartUnknownWhenSurroundingsChanged() =
        assertNull(TrainingExamples.dictatedPart(ins("Hi. ", "See you soon.", ""), "Hello. See you soon."))
    @Test fun smallFixIsCorrection() = assertTrue(TrainingExamples.isCorrection("Ray said it's fine.", "Rae said it's fine."))
    @Test fun rewriteIsNot() = assertFalse(TrainingExamples.isCorrection("Ray said it's fine.", "Never mind, I'll call you tomorrow instead."))
    @Test fun jsonl() {
        val out = TrainingExamples.toJsonl(listOf(TrainingExample(input = "ray said", trace = "Ray said.", target = "Rae said.", edited = true)))
        assertTrue(out.endsWith("\n")); val o = org.json.JSONObject(out.trim())
        assertEquals("ray said", o.getString("input")); assertEquals("Ray said.", o.getString("trace"))
        assertEquals("Rae said.", o.getString("target")); assertTrue(o.getBoolean("edited"))
    }
    @Test fun deletedIsNot() = assertFalse(TrainingExamples.isCorrection("Ray said it's fine.", ""))
}
