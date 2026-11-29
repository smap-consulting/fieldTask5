package au.smap.fieldTask.utilities

import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.hamcrest.Matchers.nullValue
import org.junit.Test

/**
 * smap - task addresses come from the server as [{"name":..,"value":..}]; older data used "key".
 */
class KeyValueJsonFnsTest {

    @Test
    fun serverTaskAddress_namesAndValues_areShown() {
        val json = """[{"name":"ref","value":"A1"},{"name":"place","value":"Kelvin Grove"}]"""
        assertThat(KeyValueJsonFns.getValues(json), equalTo("A1,Kelvin Grove"))
    }

    @Test
    fun keyValuePairs_areShown() {
        assertThat(KeyValueJsonFns.getValues("""[{"key":"ref","value":"A1"}]"""), equalTo("A1"))
    }

    @Test
    fun emptyAddress_isNull() {
        assertThat(KeyValueJsonFns.getValues("[]"), nullValue())
    }
}
