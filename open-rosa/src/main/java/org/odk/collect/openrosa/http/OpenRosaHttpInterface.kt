package org.odk.collect.openrosa.http

import java.io.File
import java.io.IOException
import java.net.URI
import java.net.URISyntaxException
import java.util.HashMap
import java.util.function.Supplier

interface OpenRosaHttpInterface {

    /**
     * Creates an http connection and sets up an input stream.
     *
     * @param uri         of the stream
     * @param contentType check the returned Mime Type to ensure it matches. "text/xml" causes a Hash to be calculated
     * @param credentials to use for this executeGetRequest request
     * @return HttpGetResult - An object containing the Stream, Hash and Headers
     * @throws Exception various Exceptions such as IOException can be thrown
     */
    @Throws(Exception::class)
    fun executeGetRequest(uri: URI, contentType: String?, credentials: HttpCredentialsInterface?): HttpGetResult // smap - nullable credentials

    /**
     * Performs an Http Head request.
     *
     * @param uri         of which to perform a Http head
     * @param credentials to use for this head request
     * @return HttpHeadResult containing status code and headers
     * @throws Exception various Exceptions such as IOException can be thrown
     */
    @Throws(Exception::class)
    fun executeHeadRequest(uri: URI, credentials: HttpCredentialsInterface?): HttpHeadResult // smap - nullable credentials

    /**
     * Uploads submission files and then list of other files to server
     *
     * @param fileList       List of Files to be uploaded
     * @param submissionFile The main file to be uploaded (Form file)
     * @param uri            where to send the submissionFile and fileList
     * @param contentLength  contentLength requested by the server
     * @param isCancelled    when non-null, the upload is aborted as soon as this starts returning
     *                       {@code true}; leave as null when cancellation is not needed
     * @return ResponseMessageParser object that contains the response XML
     * @throws IOException can be thrown if files do not exist
     */
    @Throws(Exception::class)
    fun uploadSubmissionAndFiles(
        fileList: List<@JvmSuppressWildcards File>, // smap - order swapped with submissionFile
        submissionFile: File,
        uri: URI,
        credentials: HttpCredentialsInterface?,
        status: String?, // smap
        location_trigger: String?, // smap
        survey_notes: String?, // smap
        assignment_id: String?, // smap
        contentLength: Long,
        isCancelled: Supplier<Boolean>? = null
    ): HttpPostResult

    /**
     * smap
     * Updates tasks on a Server.
     *
     * @param taskResponseJson Task data to be updated (as JSON string)
     * @param uri where to send the task status
     */
    @Throws(IOException::class, URISyntaxException::class)
    fun uploadTaskStatus(
        taskResponseJson: String,
        uri: URI,
        credentials: HttpCredentialsInterface?
    ): HttpPostResult

    /**
     * smap
     * Updates location
     */
    @Throws(IOException::class, URISyntaxException::class)
    fun uploadLocation(
        lat: String?,
        lon: String?,
        uri: URI,
        credentials: HttpCredentialsInterface?
    ): HttpPostResult

    /**
     * smap
     * Submits a file and returns the response body.
     */
    @Throws(IOException::class, URISyntaxException::class)
    fun SubmitFileForResponse(
        fileName: String,
        file: File,
        uri: URI,
        credentials: HttpCredentialsInterface?
    ): String

    /**
     * smap
     * Creates a http connection and returns the response body, as opposed to the odk service
     * that expects an xml form in the response.
     */
    @Throws(Exception::class)
    fun getRequest(
        uri: URI,
        contentType: String?,
        credentials: HttpCredentialsInterface?,
        headers: HashMap<String, String>?
    ): String

    // smap
    @Throws(Exception::class)
    fun loginRequest(uri: URI, contentType: String?, credentials: HttpCredentialsInterface?): String

    /**
     * smap - Get a file allowing extra request headers to be set.  Used to send a Range header
     * so that a large download interrupted by a poor connection can be resumed.  A 206 response
     * is accepted as well as a 200.
     */
    @Throws(Exception::class)
    fun executeGetRequestWithHeaders(
        uri: URI,
        credentials: HttpCredentialsInterface?,
        headers: HashMap<String, String>?
    ): HttpGetResult

    interface FileToContentTypeMapper {
        fun map(fileName: String): String
    }
}
