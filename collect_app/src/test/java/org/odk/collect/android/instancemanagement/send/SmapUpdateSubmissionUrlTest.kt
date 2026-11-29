package org.odk.collect.android.instancemanagement.send

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.hamcrest.MatcherAssert.assertThat
import org.hamcrest.Matchers.equalTo
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.argumentCaptor
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever
import org.odk.collect.android.projects.ProjectDependencyModule
import org.odk.collect.forms.instances.Instance
import org.odk.collect.forms.instances.InstancesRepository
import org.odk.collect.openrosa.http.OpenRosaHttpInterface
import org.odk.collect.projects.ProjectDependencyFactory
import org.odk.collect.settings.keys.ProjectKeys
import org.odk.collect.shared.settings.InMemSettings
import java.net.URI

/**
 * smap - an update of an existing record must be posted to /submission/{updateid}, otherwise the
 * server stores a second record instead of replacing the original.  Upstream rewrites of the
 * uploader have dropped this before; this test fails if they do again.
 */
@RunWith(AndroidJUnit4::class)
class SmapUpdateSubmissionUrlTest {

    private val httpInterface = mock<OpenRosaHttpInterface>()
    private val settings = InMemSettings().apply { save(ProjectKeys.KEY_SERVER_URL, "https://server.example") }
    private val module = mock<ProjectDependencyModule>().also {
        whenever(it.generalSettings).thenReturn(settings)
        whenever(it.instancesRepository).thenReturn(mock<InstancesRepository>())
    }
    private val uploader = OpenRosaServerInstanceUploader(ProjectDependencyFactory { module }, httpInterface)

    /** The URL the uploader contacts first (the HEAD request); the upload is stopped there. */
    private fun submissionUrlFor(instance: Instance): String {
        whenever(httpInterface.executeHeadRequest(any(), anyOrNull())).thenThrow(RuntimeException("stop"))
        try {
            uploader.uploadOneSubmission("project", instance, "device1", null, "test") { false }
        } catch (_: Exception) {
            // expected: the HEAD request is stopped once the URL has been captured
        }
        val uri = argumentCaptor<URI>()
        verify(httpInterface).executeHeadRequest(uri.capture(), anyOrNull())
        return uri.firstValue.toString().substringBefore("?")
    }

    private fun instance(updateId: String?, repeat: Boolean = false) = Instance.Builder()
        .formId("f1")
        .instanceFilePath("/tmp/instance.xml")
        .status(Instance.STATUS_COMPLETE)
        .updateid(updateId)
        .repeat(repeat)
        .build()

    @Test
    fun updateOfExistingRecord_isPostedToItsSubmissionUrl() {
        assertThat(
            submissionUrlFor(instance("uuid:1234")),
            equalTo("https://server.example/submission/uuid:1234")
        )
    }

    @Test
    fun newRecord_isPostedToTheSubmissionUrl() {
        assertThat(submissionUrlFor(instance(null)), equalTo("https://server.example/submission"))
    }

    @Test
    fun repeatingTask_isPostedAsANewRecord() {
        assertThat(submissionUrlFor(instance("uuid:1234", repeat = true)), equalTo("https://server.example/submission"))
    }
}
