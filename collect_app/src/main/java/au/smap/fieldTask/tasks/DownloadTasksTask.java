/*
 * Copyright (C) 2025 Smap Consulting Pty Ltd
 *
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License. You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software distributed under the License
 * is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express
 * or implied. See the License for the specific language governing permissions and limitations under
 * the License.
 */

package au.smap.fieldTask.tasks;

import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.location.Location;
import android.net.Uri;
import android.os.AsyncTask;
import androidx.core.app.NotificationCompat;

import java.net.URI;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonSyntaxException;

import org.json.JSONObject;
import org.odk.collect.android.R;
import au.smap.fieldTask.activities.NotificationActivity;
import org.odk.collect.android.application.Collect;
import au.smap.fieldTask.dao.FormsDao;
import au.smap.fieldTask.dao.InstancesDao;
import au.smap.fieldTask.dao.SmapReferencesDao;
import au.smap.fieldTask.database.TrAssignment;
import au.smap.fieldTask.database.TaskResponseAssignment;
import au.smap.fieldTask.database.TrTask;
import au.smap.fieldTask.database.TraceUtilities;

import org.odk.collect.android.backgroundwork.InstanceSubmitScheduler;
import org.odk.collect.android.projects.ProjectsDataService;
import org.odk.collect.android.instancemanagement.InstancesDataService;
import org.odk.collect.android.instancemanagement.send.InstanceUploadResult;
import org.odk.collect.android.utilities.FormsRepositoryProvider;
import org.odk.collect.android.utilities.InstancesRepositoryProvider;
import org.odk.collect.forms.FormsRepository;
import org.odk.collect.forms.instances.Instance;
import org.odk.collect.forms.instances.InstancesRepository;
import org.odk.collect.metadata.PropertyManager;
import org.odk.collect.android.notifications.NotificationManagerNotifier;
import org.odk.collect.openrosa.http.HttpCredentialsInterface;
import org.odk.collect.openrosa.http.OpenRosaHttpInterface;
import org.odk.collect.openrosa.forms.OpenRosaXmlFetcher;
import org.odk.collect.settings.keys.ProtectedProjectKeys;
import au.smap.fieldTask.preferences.AdminSharedPreferencesSmap;
import org.odk.collect.settings.keys.ProjectKeys;
import au.smap.fieldTask.preferences.GeneralSharedPreferencesSmap;
import au.smap.fieldTask.preferences.GuidanceHint;
import org.odk.collect.android.provider.FormsProviderAPI;
import org.odk.collect.android.provider.InstanceProviderAPI;
import au.smap.fieldTask.listeners.TaskDownloaderListener;
import au.smap.fieldTask.loaders.TaskEntry;
import au.smap.fieldTask.formmanagement.MultiFormDownloaderSmap;
import au.smap.fieldTask.formmanagement.ServerFormDetailsSmap;
import au.smap.fieldTask.listeners.DownloadFormsTaskListenerSmap;
import org.odk.collect.android.listeners.InstanceUploaderListener;
import org.odk.collect.android.smap.tasks.DownloadFormsTaskSmap;
import org.odk.collect.android.smap.utilities.LocationRegister;
import org.odk.collect.android.storage.StoragePathProvider;
import org.odk.collect.android.storage.StorageSubdirectory;
import au.smap.fieldTask.models.FormLocator;
import au.smap.fieldTask.models.OfflineLayer;
import au.smap.fieldTask.models.TaskCompletionInfo;
import au.smap.fieldTask.models.TaskResponse;
import org.odk.collect.android.utilities.ApplicationConstants;
import au.smap.fieldTask.utilities.ManageForm;
import au.smap.fieldTask.utilities.ManageForm.ManageFormDetails;
import au.smap.fieldTask.utilities.ManageFormResponse;
import au.smap.fieldTask.utilities.SubmissionAuthGate;
import au.smap.fieldTask.utilities.Utilities;
import org.odk.collect.android.utilities.WebCredentialsUtils;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.Type;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.TimeUnit;

import javax.inject.Inject;

import androidx.localbroadcastmanager.content.LocalBroadcastManager;
import timber.log.Timber;


/**
 * Background task for downloading tasks
 *
 * @author Neil Penman (neilpenman@gmail.com)
 *
 * Instance Status Values
 * -> closed  : if cancelled and synchronised
 * -> closed  : if submitted and synchronised
 * -> accepted : when new task created
 * -> cancelled : if task/case open on phone but deleted on server
 */
public class DownloadTasksTask extends AsyncTask<Void, String, HashMap<String, String>> {

	private TaskDownloaderListener mStateListener;
	HashMap<String, String> results = null;
    ArrayList<TaskEntry> tasks = new ArrayList<>();
    HashMap<String, TaskStatus> taskMap = new HashMap<>();
    Gson gson = null;
    TaskResponse tr = null;                         // Data returned from the server
    String serverUrl = null;                        // Current server
    String source = null;                           // Server name
    String taskURL = null;                          // Url to get tasks
    int count;                                      // Record number of deletes

    // smap - retry transient network failures on slow/flaky connections
    private static final int MAX_REFRESH_RETRIES = 3;           // total attempts
    private static final long INITIAL_RETRY_BACKOFF_MS = 2000;  // doubled each retry

    @Inject
    OpenRosaHttpInterface httpInterface;

    @Inject
    WebCredentialsUtils webCredentialsUtils;

    @Inject
    PropertyManager propertyManager;

    @Inject
    InstancesRepositoryProvider instancesRepositoryProvider;

    @Inject
    FormsRepositoryProvider formsRepositoryProvider;

    @Inject
    org.odk.collect.settings.SettingsProvider settingsProvider;

    @Inject
    InstanceSubmitScheduler instanceSubmitScheduler;    // smap - cancel ODK auto-send before smap upload

    @Inject
    ProjectsDataService projectsDataService;            // smap - needed to get project id for cancelSubmit

    @Inject
    InstancesDataService instancesDataService;          // smap - submits completed forms within the refresh

    @Inject
    org.odk.collect.async.Scheduler scheduler;          // smap - schedules the offline layer download

    @Inject
    org.odk.collect.android.storage.StoragePathProvider storagePathProvider;    // smap - offline layers

    private boolean manual;     // smap - user initiated refresh, bypasses the submission auth gate

    private InstancesRepository instancesRepository;
    private FormsRepository formsRepository;
    private FormsDao formsDao;
    private NotificationManager notificationManager;

    private class TaskStatus {
        public long tid;
        public String status;
        public boolean keep;
        public long uploadTime;     // smap - server _upload_time of the record last downloaded

        public TaskStatus(long tid, String status, long uploadTime) {
            this.tid = tid;
            this.status = status;
            this.uploadTime = uploadTime;
            keep = false;
        }
    }

    private class CancelException extends Exception {

        public CancelException(String msg) {
            super(msg);
        }
    }

	public DownloadTasksTask(){
        Collect.getInstance().getComponent().inject(this);
        notificationManager = (NotificationManager) Collect.getInstance().getSystemService(Context.NOTIFICATION_SERVICE);
    }
    /*
     * Add a custom date parser as old versions of the server will send an invalid date format
     */
    public class DateDeserializer implements JsonDeserializer<Date> {
        public Date deserialize(JsonElement json, Type typeOfT, JsonDeserializationContext context) {
            SimpleDateFormat sdfOld = new SimpleDateFormat("dd/MM/yyyy HH:mm");
            SimpleDateFormat sdfNew = new SimpleDateFormat("yyyy-MM-dd HH:mm");
            sdfOld.setTimeZone(TimeZone.getTimeZone("UTC"));
            sdfNew.setTimeZone(TimeZone.getTimeZone("UTC"));
            Date date = null;
            try {
                Timber.i("Date string primitive: %s", json.getAsJsonPrimitive().getAsString());
                try {
                    date = sdfNew.parse(json.getAsJsonPrimitive().getAsString());
                } catch (Exception e) {
                    date = sdfOld.parse(json.getAsJsonPrimitive().getAsString());
                }
                Timber.i("Parsed date: %s", date.getTime());
                return date;
            } catch (ParseException e) {
                e.printStackTrace();
            }
            return date;
        }
    }


    @Override
    public HashMap<String, String> doInBackground(Void... values) {

		results = new HashMap<String,String>();
        source = Utilities.getSource();
        serverUrl = settingsProvider.getUnprotectedSettings().getString(ProjectKeys.KEY_SERVER_URL);
        taskURL = serverUrl + "/surveyKPI/myassignments?orgs=true&noprojects=true&linked=true&manifests=true";

        // Initialize repositories from providers (needed for setRepositories call)
        instancesRepository = instancesRepositoryProvider.create();
        formsRepository = formsRepositoryProvider.create();

        // Should mostly work may be better to add a lock however any error is recoverable
        if(Collect.getInstance().isDownloading()) {
            return null;
        } else {
            Collect.getInstance().setDownloading(true);
        }

        try {

            // Show notification that refresh has started
            NotificationCompat.Builder builder = new NotificationCompat.Builder(
                    Collect.getInstance(),
                    NotificationManagerNotifier.COLLECT_NOTIFICATION_CHANNEL)
                    .setContentTitle(Collect.getInstance().getString(org.odk.collect.strings.R.string.app_name))
                    .setContentText(Collect.getInstance().getBaseContext().getString(R.string.smap_refresh_started))
                    .setSmallIcon(org.odk.collect.icons.R.drawable.ic_notification_small)
                    .setAutoCancel(true);
            notificationManager.notify(NotificationActivity.NOTIFICATION_ID, builder.build());

            synchronise();      // Synchronise the phone with the server
        } finally {
            // Set refresh done notification icon
            StringBuilder message = Utilities.getUploadMessage(results);

            Intent notifyIntent = new Intent(Collect.getInstance(), NotificationActivity.class);
            notifyIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            notifyIntent.putExtra(NotificationActivity.NOTIFICATION_MESSAGE, message.toString().trim());
            PendingIntent pendingNotify = PendingIntent.getActivity(Collect.getInstance(), 0,
                    notifyIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

            // Show notification that refresh is complete
            NotificationCompat.Builder completeBuilder = new NotificationCompat.Builder(
                    Collect.getInstance(),
                    NotificationManagerNotifier.COLLECT_NOTIFICATION_CHANNEL)
                    .setContentTitle(Collect.getInstance().getString(org.odk.collect.strings.R.string.app_name))
                    .setContentText(message.toString().trim())
                    .setSmallIcon(org.odk.collect.icons.R.drawable.ic_notification_small)
                    .setContentIntent(pendingNotify)
                    .setAutoCancel(true);
            notificationManager.notify(NotificationActivity.NOTIFICATION_ID, completeBuilder.build());

            Collect.getInstance().setDownloading(false);
        }

        // Refresh task list
        Intent intent = new Intent("org.smap.smapTask.refresh");
        LocalBroadcastManager.getInstance(Collect.getInstance()).sendBroadcast(intent);
        Timber.i("######## send org.smap.smapTask.refresh from downloadTasksTask");  // smap

        return results;
    }

    @Override
    protected void onPostExecute(HashMap<String, String> value) {
        synchronized (this) {
            if (mStateListener != null) {
                if(value == null) {
                    // Pause for 1 second to allow the user to see the progress dialog
                    try {
                        TimeUnit.SECONDS.sleep(1);
                    } catch (Exception e) {

                    }
                }
                mStateListener.taskDownloadingComplete(value);
            }
        }
    }

    /*
     * Clean up after cancel
     */
    @Override
    protected void onCancelled() {
        // smap - notify listener so dialog is dismissed and instances data is refreshed
        synchronized (this) {
            if (mStateListener != null) {
                mStateListener.taskDownloadingComplete(null);
            }
        }
    }

    @Override
    protected void onProgressUpdate(String... values) {
        synchronized (this) {
            if (mStateListener != null && values.length > 0) {
                mStateListener.progressUpdate(values[0]);
            }
        }

    }

    public void setDownloaderListener(TaskDownloaderListener sl, Context context) {
        synchronized (this) {
            mStateListener = sl;
        }
    }

    /**
     * smap - mark this refresh as user initiated so it bypasses the submission auth gate.
     */
    public void setManual(boolean manual) {
        this.manual = manual;
    }


    /*
     * Synchronise the tasks stored on the phone with those on the server
     */
    private void synchronise() {

    	Timber.i("Synchronise()");

        if(source != null && !source.equals("none")) {
	        try {

                /*
                 * Close tasks which were cancelled on the phone and
                 *  have been synchronised with the server
                 */
                count = Utilities.markClosedTasksWithStatus(Utilities.STATUS_T_CANCELLED);
                if(count > 0) {
                    results.put(Collect.getInstance().getString(R.string.smap_cancelled), count +
                            " " + Collect.getInstance().getString(R.string.smap_deleted));
                }

                /*
                 * Mark closed any surveys that were submitted last time and not deleted
                 */
                Utilities.markClosedTasksWithStatus(Utilities.STATUS_T_SUBMITTED);

                /*
                 * Submit completed forms before fetching tasks from server so the server
                 * response reflects up-to-date task statuses. Newly-unorphaned instances
                 * (whose form was just re-downloaded) will be submitted on the next refresh.
                 */
                HashMap<String, String> submitMessages = submitCompletedForms();
                if (submitMessages != null) {
                    results.putAll(submitMessages);
                }

	            if(isCancelled()) { throw new CancelException("cancelled"); };		// Return if the user cancels

                /*
                 * Get an array of the existing server tasks on the phone and create a hashmap indexed on the assignment id
                 */
                int repaired = Utilities.repairRelabelledTasks();
                if(repaired > 0) {
                    Timber.i("Repaired %d tasks relabelled as a case", repaired);
                }
                int removed = Utilities.removeDuplicateTasks();
                if(removed > 0) {
                    Timber.i("Removed %d duplicate copies of tasks", removed);
                }
                Utilities.getTasks(tasks, false, ApplicationConstants.SortingOrder.BY_NAME_ASC, "", true, false, true);
                for(TaskEntry t : tasks) {
                    taskMap.put(getTaskCaseString(t.taskType, t.assId, t.updateId), new TaskStatus(t.id, t.taskStatus, t.uploadTime));
                }

                /*
	        	 * Get new forms and tasks from the server
	        	 */
                publishProgress(Collect.getInstance().getString(R.string.smap_new_forms));

                Uri u = Uri.parse(taskURL);

                HashMap<String, String> headers = new HashMap<String, String> ();
                // Send location with request (if available and permitted)
                LocationRegister lr = new LocationRegister();
                if(lr.taskLocationEnabled()) {
                    try {
                        Location locn = Collect.getInstance().getLocation();
                        if (locn != null) {
                            String lat = String.valueOf(locn.getLatitude());
                            String lon = String.valueOf(locn.getLongitude());
                            headers.put("lat", lat);
                            headers.put("lon", lon);
                        }
                    } catch (Exception e) {
                        Timber.i("Failed to getlocations :%s", e.getMessage());
                    }
                }
                // Send device time, device id and fieldTask version with request
                headers.put("devicetime", String.valueOf(System.currentTimeMillis()));
                headers.put("deviceid", propertyManager.reload().getSingularProperty(PropertyManager.PROPMGR_DEVICE_ID));
                headers.put("appversion", Collect.getInstance().getString(org.odk.collect.strings.R.string.app_version));
                headers.put("Cache-Control", "no-cache");

                URI uri = URI.create(taskURL);
                String resp = getTasksWithRetry(uri, headers);
                GsonBuilder gb = new GsonBuilder().registerTypeAdapter(Date.class, new DateDeserializer());
                gson = gb.create();

                if(resp.equals("Unauthorized")) {
                    throw new Exception(resp);
                }
                tr = gson.fromJson(resp, TaskResponse.class);
                Timber.i("Message:%s", tr.message);

                // Report time difference
                if(Math.abs(tr.time_difference) > 60000 ) {
                    String msg = Collect.getInstance().getString(R.string.smap_time_difference);
                    long minutes = tr.time_difference / 60000;
                    msg = msg.replace("%s", String.valueOf(minutes));
                    results.put(Collect.getInstance().getString(R.string.smap_warning) + ":", msg );
                }

                if(isCancelled()) { throw new CancelException("cancelled"); };		// Return if the user cancels

                updateSettings();       // Update device settings with values returned from server

                /*
                 * Synchronise forms
                 *  Get any forms the user does not currently have
                 *  Delete any forms that are no longer accessible to the user
                 */
                Map<ServerFormDetailsSmap, String> outcome = synchroniseForms(tr.forms);
                if(outcome != null) {
                    for (ServerFormDetailsSmap key : outcome.keySet()) {
                        results.put(key.getFormName(), outcome.get(key));
                    }
                }

                if(isCancelled()) { throw new CancelException("cancelled"); };		// Return if the user cancels

                /*
                 * Apply task changes
                 *  Add new tasks
                 *  Update the status of tasks on the phone that have been cancelled on the server
                 */
                addAndUpdateEntries();
                getInitialDataForTask();

                /*
                 * Record the offline map layers assigned to this user and ask for them to be
                 * downloaded.  The files are large so this is deferred until the device has wifi,
                 * the user can start a download on mobile data from the layer picker.
                 */
                updateOfflineLayers();

            	/*
            	 * Notify the server of the phone state
            	 *  (1) Update on the server all tasks that have a status of "accepted", "rejected" or "submitted" or "cancelled" or "completed"
            	 *      Note in the case of "cancelled" the client is merely acknowledging that it received the cancellation notice
            	 *  (2) Pass the list of forms and versions that have been applied back to the server
            	 */
		        updateTaskStatusToServer();

                if(isCancelled()) { throw new CancelException("cancelled"); }		// Return if the user cancels


            	/*
            	 * Mark entries that we are finished with as closed
            	 */
                Utilities.deleteRejectedTasks();    // Adds the deleted date if it is not already there and removes files
                count = Utilities.markClosedTasksWithStatus(Utilities.STATUS_T_REJECTED);
                if(count > 0) {
                    results.put(Collect.getInstance().getString(R.string.smap_rejected), count +
                            " " + Collect.getInstance().getString(R.string.smap_deleted));
                }

                /*
                 * Clean up shared organisation files
                 */
                cleanUpOrganisationFiles(tr.current_org);

                /*
                 * Update details on linked surveys
                 */
                SmapReferencesDao refDao = new SmapReferencesDao();
                refDao.updateReferences(tr.refSurveys);

	        } catch(JsonSyntaxException e) {

	        	Timber.e("JSON Syntax Error:" + " for URL " + taskURL);
	        	publishProgress(e.getMessage());
	        	e.printStackTrace();
	        	results.put(Collect.getInstance().getString(R.string.smap_error) + ":", e.getMessage());

	        } catch (CancelException e) {

	        	Timber.i("Info: Download cancelled by user.");

	        } catch (Exception e) {

	        	Timber.e("Error:" + " for URL " + taskURL);
                e.printStackTrace();
                String msg = Utilities.translateMsg(e, null);
	        	publishProgress(msg);
	        	results.put(Collect.getInstance().getString(R.string.smap_error) + ":", msg );

	        }
        }
    }

    /**
     * smap - Fetch tasks from the server, retrying transient network failures with
     * exponential back-off. On slow/flaky connections the socket can be aborted
     * mid-transfer (e.g. "Software caused connection abort"); such IOExceptions are
     * retried. Non-network errors fail fast. Honours cancellation between attempts.
     */
    private String getTasksWithRetry(URI uri, HashMap<String, String> headers) throws Exception {
        HttpCredentialsInterface credentials = webCredentialsUtils.getCredentials(uri);
        long backoff = INITIAL_RETRY_BACKOFF_MS;
        int attempt = 0;
        while (true) {
            try {
                return httpInterface.getRequest(uri, "application/json", credentials, headers);
            } catch (IOException e) {
                attempt++;
                if (attempt >= MAX_REFRESH_RETRIES || isCancelled()) {
                    throw e;
                }
                Timber.w("Refresh network error (attempt %d/%d): %s - retrying in %dms",
                        attempt, MAX_REFRESH_RETRIES, e.getMessage(), backoff);
                publishProgress(Collect.getInstance().getString(
                        R.string.smap_retrying, attempt, MAX_REFRESH_RETRIES));
                try {
                    Thread.sleep(backoff);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw e;
                }
                if (isCancelled()) {
                    throw new CancelException("cancelled");
                }
                backoff *= 2;
            }
        }
    }

    private void getInitialDataForTask() throws Exception {
        HashMap<String, String> headers = new HashMap<String, String> ();
        LocationRegister lr = new LocationRegister();
        if(lr.taskLocationEnabled()) {
            try {
                Location locn = Collect.getInstance().getLocation();
                if (locn != null) {
                    String lat = String.valueOf(locn.getLatitude());
                    String lon = String.valueOf(locn.getLongitude());
                    headers.put("lat", lat);
                    headers.put("lon", lon);
                }
            } catch (Exception e) {
                Timber.i("Failed to getlocations :%s", e.getMessage());
            }
        }
        headers.put("Cache-Control", "no-cache");
        InstancesDao dao = new InstancesDao();
        if(tr.taskAssignments != null) {
            for (TaskResponseAssignment ta : tr.taskAssignments) {
                if (ta.task.id > 0) { // A task not a case
                    String taskDetailsURL = serverUrl + "/api/v1/tasks/" + ta.task.id;
                    URI uri = URI.create(taskDetailsURL);
                    String resp = httpInterface.getRequest(uri, "application/json", webCredentialsUtils.getCredentials(uri), headers);
                    JSONObject jObject = new JSONObject(resp);
                    JSONObject initialData = null;
                    JSONObject values = null;
                    if (jObject.has("initial_data")) {
                        initialData = jObject.getJSONObject("initial_data");
                        values = initialData.getJSONObject("values");
                    }
                    if (initialData != null) {
                        try {
                            ta.task.phone = values.getString("Phone");
                            ContentValues contentValues = new ContentValues();
                            contentValues.put(InstanceProviderAPI.InstanceColumns.PHONE, ta.task.phone);
                            String where = "tTitle = ?";
                            dao.updateInstance(contentValues, where, new String[]{ta.task.title});
                        } catch (Exception e) {
                            Timber.i("Failed to add phone value %s", e.getMessage());
                        }
                    }
                }
            }
        }
    }

    /**
     * smap - Submits finalised forms as part of a refresh.
     *
     * Returns a map of instance id to user facing message, or null if nothing was sent.
     */
    private HashMap<String, String> submitCompletedForms() {

        // smap - skip automatic submission while the server is rejecting our credentials. A manual
        // refresh always tries, so the user is never stuck waiting for the window to expire.
        if (!manual && new SubmissionAuthGate(settingsProvider.getUnprotectedSettings()).isBlocked()) {
            Timber.i("Skipping submission of completed forms - credentials rejected recently");
            return null;
        }

        String selection = InstanceProviderAPI.InstanceColumns.SOURCE + "=? and (" + InstanceProviderAPI.InstanceColumns.STATUS + "=? or " +
        		InstanceProviderAPI.InstanceColumns.STATUS + "=?)" +
                " and " + InstanceProviderAPI.InstanceColumns.DELETED_DATE + " is null ";
        String selectionArgs[] = {
        		Utilities.getSource(),
        		Instance.STATUS_COMPLETE,
                Instance.STATUS_SUBMISSION_FAILED
            };

        // Skip orphan instances whose form no longer exists in DB
        Set<String> activeFormIds = Utilities.getActiveFormIds();

        ArrayList<Long> toUpload = new ArrayList<Long>();
        Cursor c = null;
        try {
            c = Collect.getInstance().getContentResolver().query(InstanceProviderAPI.InstanceColumns.CONTENT_URI, null, selection,
                selectionArgs, null);

            if (c != null && c.getCount() > 0) {
                c.move(-1);
                while (c.moveToNext()) {
                    String formId = c.getString(c.getColumnIndexOrThrow(InstanceProviderAPI.InstanceColumns.JR_FORM_ID));
                    if (!activeFormIds.contains(formId)) {
                        Timber.i("Skipping upload of orphan instance (form not in DB): %s", formId);
                        continue;
                    }
                    Long l = c.getLong(c.getColumnIndexOrThrow(InstanceProviderAPI.InstanceColumns._ID));
                    toUpload.add(Long.valueOf(l));
                }
            }

            } catch (Exception e) {
            	e.printStackTrace();
            } finally {
                if (c != null) {
                    c.close();
                }
            }

            if(toUpload.size() > 0) {
                // smap - cancel ODK WorkManager auto-send to prevent double-upload race with this task
                try {
                    instanceSubmitScheduler.cancelSubmit(projectsDataService.requireCurrentProject().getUuid());
                } catch (Exception e) {
                    Timber.w(e, "Failed to cancel auto-send before smap upload");
                }

                List<Instance> instances = new ArrayList<>();
                for (Long id : toUpload) {
                    Instance instance = instancesRepository.get(id);
                    if (instance != null) {
                        instances.add(instance);
                    }
                }

                if (instances.isEmpty()) {
                    return null;
                }

                publishProgress(Collect.getInstance().getString(R.string.smap_submitting, instances.size()));
                Timber.i("Submitting " + instances.size() + " finalised surveys");

                // smap - runs synchronously; we are already on a background thread
                List<InstanceUploadResult> uploadResults = instancesDataService.sendInstances(
                        projectsDataService.requireCurrentProject().getUuid(),
                        instances,
                        "",
                        null,
                        null,
                        Collect.getInstance().getString(org.odk.collect.strings.R.string.success),
                        () -> false,
                        (current, total) -> {
                            if (mStateListener instanceof InstanceUploaderListener) {
                                ((InstanceUploaderListener) mStateListener).progressUpdate(current, total);
                            }
                            return kotlin.Unit.INSTANCE;
                        });

                HashMap<String, String> messagesByInstanceId = new HashMap<>();
                for (InstanceUploadResult uploadResult : uploadResults) {
                    String message = uploadResult instanceof InstanceUploadResult.Success
                            ? ((InstanceUploadResult.Success) uploadResult).getMessage()
                            : ((InstanceUploadResult.Error) uploadResult).getException().getMessage();
                    messagesByInstanceId.put(uploadResult.getInstance().getDbId().toString(), message);
                }

                if (mStateListener instanceof InstanceUploaderListener) {
                    ((InstanceUploaderListener) mStateListener).uploadingComplete(messagesByInstanceId);
                }

                return messagesByInstanceId;
            } else {
            	return null;
            }

    }

    /*
	 * Loop through the task entries in the database
	 *  (1) Update on the server all that have a status of "accepted", "rejected" or "submitted"
	 *  (2) Send details on submitted tasks, such as where they were completed and optionally the trace of user movements, to the server
	 */
	private void updateTaskStatusToServer() throws Exception {

        TaskResponse updateResponse = new TaskResponse();

        // Add device id to response
        updateResponse.deviceId = propertyManager.reload().getSingularProperty(PropertyManager.PROPMGR_DEVICE_ID);

        // Get tasks that have not been synchronised
        ArrayList<TaskEntry> nonSynchTasks = new ArrayList<TaskEntry>();
        Utilities.getTasks(nonSynchTasks, true, ApplicationConstants.SortingOrder.BY_NAME_ASC, "", true, false, true);

        /*
         * Set updates to task status
         */
        updateResponse.taskAssignments = new ArrayList<TaskResponseAssignment> ();          // Updates to task status

        /*
         * Get details on non synchronised tasks or on cases
         */
        for(TaskEntry t : nonSynchTasks) {
  	  		if(t.taskStatus != null && (t.isSynced.equals(Utilities.STATUS_SYNC_NO)
                    || (t.taskType != null && t.taskType.equals("case") && t.taskStatus.equals("rejected")))) {
  	  			TaskResponseAssignment ta = new TaskResponseAssignment();
  	  			ta.assignment = new TrAssignment();
  	  			ta.assignment.assignment_id = (int) t.assId;
  	  			ta.assignment.dbId = t.id;
  	  			ta.assignment.assignment_status = t.taskStatus;
                ta.assignment.task_comment = t.taskComment;
                ta.assignment.uuid = t.uuid;

                // Details required for cases
                ta.task = new TrTask();
                ta.task.id = t.taskId;
                ta.task.type = t.taskType;
                ta.task.update_id = t.updateId;
                ta.task.form_id = t.jrFormId;

	            updateResponse.taskAssignments.add(ta);

	            Timber.i("################## Task Comment: %s", t.taskComment);
  	  		}
        }

        /*
         * Set details on submitted tasks
         */
        updateResponse.taskCompletionInfo = new ArrayList<>();   // Details on completed tasks

        for (TaskEntry t : nonSynchTasks) {
            if ((t.taskStatus.equals(Utilities.STATUS_T_SUBMITTED) || t.taskStatus.equals(Utilities.STATUS_T_CLOSED))
                    && t.isSynced.equals(Utilities.STATUS_SYNC_NO)) {
                TaskCompletionInfo tci = new TaskCompletionInfo();
                tci.actFinish = t.actFinish;
                tci.lat = t.actLat;
                tci.lon = t.actLon;
                tci.ident = t.ident;
                tci.uuid = t.uuid;
                tci.assId = t.assId;

                updateResponse.taskCompletionInfo.add(tci);
            }
        }

        /*
         * Send user trail if enabled
         */
        boolean sendLocation = (Boolean) GeneralSharedPreferencesSmap.getInstance().get(ProjectKeys.KEY_SMAP_USER_LOCATION);
        long lastTraceIdSent = 0;
        if(sendLocation) {
            // Get Points
            updateResponse.userTrail = new ArrayList<>(100);
            lastTraceIdSent = TraceUtilities.getPoints(updateResponse.userTrail, 10000, false);
        }

        Collect.getInstance().setSavedLocation(null);

        /*
         * Tell the server which offline map layers this device holds so an administrator can
         * see how a layer is rolling out
         */
        updateResponse.offlineLayersHeld = getHeldOfflineLayers();

        if(updateResponse.taskAssignments.size() > 0 ||
                (updateResponse.taskCompletionInfo != null && updateResponse.taskCompletionInfo.size() > 0) ||
                (updateResponse.userTrail != null && updateResponse.userTrail.size() > 0) ||
                (updateResponse.offlineLayersHeld != null && updateResponse.offlineLayersHeld.size() > 0)) {

            publishProgress(Collect.getInstance().getString(R.string.smap_update_task_status));

            URI uri = URI.create(taskURL);
            try {
                // OOM
                // Serialize TaskResponse to JSON
                Gson gson = new GsonBuilder().disableHtmlEscaping().setDateFormat("yyyy-MM-dd HH:mm").create();
                String taskResponseJson = gson.toJson(updateResponse);
                httpInterface.uploadTaskStatus(taskResponseJson, uri, webCredentialsUtils.getCredentials(uri));
            } catch (Exception e) {
                results.put(Collect.getInstance().getString(R.string.smap_get_tasks),
                        e.getMessage());
                throw new Exception(e.getMessage());
            }


            for (TaskResponseAssignment ta : updateResponse.taskAssignments) {
                Utilities.setTaskSynchronized(ta.assignment.dbId);        // Mark the task status as synchronised
            }
            TraceUtilities.deleteSource(lastTraceIdSent);
        }
	}

	/*
     * Loop through the entries from the source
     *   (1) Add entries that have a status of "new", "accepted" and are not already on the phone
     *   (2) Update the status of database entries where the source status is set to "cancelled"
     */
	private void addAndUpdateEntries() throws Exception {

    	if(tr.taskAssignments != null) {
            int count = 1;
        	for(TaskResponseAssignment ta : tr.taskAssignments) {

                if(isCancelled()) { throw new CancelException("cancelled"); };		// Return if the user cancels

                TrAssignment assignment = ta.assignment;

                Timber.i("Task: " + assignment.assignment_id +
                        " Status:" + assignment.assignment_status +
                        " Comment:" + assignment.task_comment +             // Keep this to prevent attributes that are used by GSON from being optimised away
                        " Address: " + ta.task.address +
                        " NFC: " + ta.task.location_trigger +
                        " Form: " + ta.task.form_id + " version: " + ta.task.form_version);


                // Find out if this task is already on the phone
                TaskStatus ts = getExistingTaskStatus(ta.task.type, assignment.assignment_id, ta.task.update_id);
                /*
                 * Download from the server when this is a new task, or when it is a case /
                 * reference (not rejected) whose record has changed on the server. Change is
                 * detected via the server's _upload_time (update_time); an unchanged case /
                 * reference is left untouched to avoid needless re-downloads on slow links.
                 */
                boolean isCaseOrReference = ta.task.type != null
                        && (ta.task.type.equals("case") || ta.task.type.equals("reference"));
                boolean serverRecordIsNewer = ts != null && ta.task.update_time > ts.uploadTime;
                if(ts == null ||
                        (isCaseOrReference && !ts.status.equals(Utilities.STATUS_T_REJECTED) && serverRecordIsNewer)) {
                    Timber.i("New or updated task/case: %s", assignment.assignment_id);
                    // smap - a repeating task stays assigned after it is submitted; a device that does
                    // not have it yet (e.g. a new install) must still get it
                    if(assignment.assignment_status.equals(Utilities.STATUS_T_ACCEPTED) ||
                            assignment.assignment_status.equals(Utilities.STATUS_T_NEW) ||
                            (ta.task.repeat && assignment.assignment_status.equals(Utilities.STATUS_T_SUBMITTED)
                                    && !hasInstanceForAssignment(assignment.assignment_id))) {

                        // Ensure the instance data is available on the phone
                        // Use update_id in preference to initial_data url
                        if(tr.version < 1) {
                            if(ta.task.update_id != null) {
                                ta.task.initial_data = serverUrl + "/instanceXML/" +
                                        ta.task.form_id + "/0?key=instanceid&keyval=" + ta.task.update_id;
                            }
                        } else {
                            if(ta.task.initial_data_source != null && ta.task.initial_data_source.equals("task")) {
                                ta.task.initial_data = serverUrl + "/webForm/instance/" +
                                        ta.task.form_id + "/task/" + ta.task.id;
                            } else {
                                if(ta.task.update_id != null) {
                                    ta.task.initial_data = serverUrl + "/webForm/instance/" +
                                            ta.task.form_id + "/" + ta.task.update_id;
                                }
                            }
                        }
                        Timber.i("Instance url: %s", ta.task.initial_data);

                        // Add instance data
                        ManageForm mf = new ManageForm();
                        ManageFormResponse mfr = mf.insertInstance(ta, assignment.assignment_id, source, serverUrl, tr.version);
                        if(!mfr.isError) {
                            results.put(ta.task.title, Collect.getInstance().getString(R.string.smap_created));
                            publishProgress(ta.task.title, Integer.valueOf(count).toString(), Integer.valueOf(tr.taskAssignments.size())
                                    .toString());
                        } else if(ts == null) {
                            // A record the phone does not yet have failed to download - report it
                            publishProgress(ta.task.title + " : Failed", Integer.valueOf(count).toString(), Integer.valueOf(tr.taskAssignments.size())
                                    .toString());
                            results.put(ta.task.title, "Creation failed: " + mfr.statusMsg );
                        } else {
                            // Re-download of an already-present case/reference failed (usually a
                            // transient network error). The existing copy is preserved, so keep
                            // it quietly and retry on the next refresh instead of alarming the user.
                            Timber.w("Will retry next refresh - failed to update existing record %s: %s",
                                    ta.task.title, mfr.statusMsg);
                        }

                    }
                } else {        	// Existing task
                    Timber.i("Existing Task: " + assignment.assignment_id + " : " + assignment.assignment_status);

                    // Update the task if its status is not incomplete and it has not beeen rejected
                    if(assignment.assignment_status.equals(Utilities.STATUS_T_CANCELLED) && !ts.status.equals(Utilities.STATUS_T_CANCELLED)
                            && !ts.status.equals(Utilities.STATUS_T_REJECTED)) {
                        Utilities.setStatusForAssignment(assignment.assignment_id, assignment.assignment_status);
                        results.put(ta.task.title, assignment.assignment_status);
                    }
                    Utilities.updateParametersForAssignment(assignment.assignment_id, ta);

                }
            }// end tasks loop
    	}

        // Remove any tasks that have been deleted from the server
        Utilities.rejectObsoleteTasks(tr.taskAssignments);
        Utilities.deleteUnassignedCases(tr.taskAssignments);

    	// Clean up the history table and remove old deleted instances
        Utilities.cleanHistory();

    	return;
	}

	/*
     * Synchronise the forms on the server with those on the phone
     *   (1) Download forms on the server that are not on the phone
     *   (2) Delete forms not on the server or older versions of forms
     *       unless there is an uncompleted data instance using that form
     */
	private Map<ServerFormDetailsSmap, String> synchroniseForms(List<FormLocator> forms) throws Exception {


		Map<ServerFormDetailsSmap, String> dfResults = null;

    	if(forms == null) {
        	publishProgress(Collect.getInstance().getString(R.string.smap_no_forms));
    	} else {

    		HashMap <String, String> formMap = new HashMap <String, String> ();
          	ManageForm mf = new ManageForm();
    		ArrayList<ServerFormDetailsSmap> toDownload = new ArrayList<> ();

    		// Create an array of ODK form details
        	for(FormLocator form : forms) {
        		String formVersionString = String.valueOf(form.version);
        		ManageFormDetails mfd = mf.getFormDetails(form.ident, formVersionString, source);    // Get the form details
                Timber.i("+++ Form: " + form.ident + ":" + formVersionString);
        		if(!mfd.exists || form.hasManifest) {
                    Timber.i("+++ Form does not exist or is has a manifest: " + form.ident + ":" + formVersionString +
                            " has manifest: " + form.hasManifest);
        			form.url = serverUrl + "/formXML?key=" + form.ident;	// Set the form url from the server address and form ident
        			if(form.hasManifest) {
        				form.manifestUrl = serverUrl + "/xformsManifest?key=" + form.ident;
        			}

                    ServerFormDetailsSmap fd = new ServerFormDetailsSmap(
                            form.name,
                            form.url,
                            form.ident,
                            formVersionString,
                            null,      // manifest hash
                            form.hasManifest,   // Are newer media files available
                            form.mediaFiles,
                            form.manifestUrl,
                            mfd.exists,
                            form.tasks_only,
                            form.read_only,
                            form.search_local_data,
                            mfd.formPath,
                            form.project,
                            mfd.formMediaPath
                        );
        			toDownload.add(fd);
        		} else {
                    // Update form details
                    mf.updateFormDetails(mfd.id, form.name, form.tasks_only,
                            form.read_only, form.search_local_data);
                }

        		// Store a hashmap of new forms so we can delete existing forms not in the list
        		String entryHash = form.ident + "_v_" + form.version;
        		formMap.put(entryHash, entryHash);
        	}

            // Delete any forms no longer required
            Timber.i("=================================  delete forms");
            mf.deleteForms(formMap, results);

            MultiFormDownloaderSmap multiFormDownloader = new MultiFormDownloaderSmap(
                    new OpenRosaXmlFetcher(httpInterface, webCredentialsUtils, propertyManager.getSingularProperty(PropertyManager.PROPMGR_DEVICE_ID)),
                    formsRepository,
                    propertyManager);
            Timber.i("Downloading " + toDownload.size() + " forms");
            if(toDownload.size() > 0) {
                DownloadFormsTaskSmap downloadFormsTask = new DownloadFormsTaskSmap(multiFormDownloader);
                //publishProgress(Collect.getInstance().getString(R.string.smap_downloading, toDownload.size()));

                downloadFormsTask.setDownloaderListener((DownloadFormsTaskListenerSmap) mStateListener);
                dfResults = downloadFormsTask.doInBackground(toDownload);   // Not in background as called directly
            }

        	processSharedFiles();   // Remove shared files no longer used, load shared sql files
    	}

    	return dfResults;
	}

    /*
     * Remove any shared media files from the current organisation that are not referenced by a form
     */
    private void processSharedFiles() {

        HashMap<String, String> referencedFiles = new HashMap<> ();

        formsDao = new FormsDao();

        File orgMediaDir = new File(Utilities.getOrgMediaPath());
        Timber.i("====================== Check shared files");
        if (orgMediaDir.exists() && orgMediaDir.isDirectory()) {

            //publishProgress(Collect.getInstance().getString(R.string.smap_downloading, sharedMedia.size())); TODO

            // 1. Get the list of shared files
            File[] sharedFiles = orgMediaDir.listFiles();
            for(File sf : sharedFiles) {
                Timber.i( "Shared File: %s", sf.getAbsolutePath());
            }

            // 2. Get the files used by this organisation
            if(sharedFiles.length > 0) {
                Cursor cursor = null;
                try {
                    cursor = formsDao.getFormsCursor();
                    if (cursor == null) {
                        publishProgress("Internal Error: Unable to access Forms content provider\r\n");
                        return;
                    }

                    cursor.moveToPosition(-1);

                    while (cursor.moveToNext()) {
                        // Get the media files for each form
                        String f = cursor.getString(
                                cursor.getColumnIndexOrThrow(FormsProviderAPI.FormsColumns.FORM_FILE_PATH));
                        if (f != null) {
                            int idx = f.lastIndexOf('.');
                            if (idx >= 0) {
                                String mPath = new StoragePathProvider().getDirPath(StorageSubdirectory.FORMS) + File.separator + f.substring(0, idx) + "-media";
                                File mDir = new File(mPath);
                                Timber.i("Media Dir is: %s", mPath);
                                if (mDir.exists() && mDir.isDirectory()) {
                                    File[] mFiles = mDir.listFiles();
                                    for (File mf : mFiles) {
                                        Timber.i("Adding reference file: %s", mf.getName());
                                        referencedFiles.put(mf.getName(), mf.getName());
                                    }
                                }
                            }
                        }
                    }

                } finally {
                    if (cursor != null) {
                        cursor.close();
                    }
                }

                // 3. Remove shared files that are not referenced
                for(File sf : sharedFiles) {
                    if(referencedFiles.get(sf.getName()) == null) {
                        Timber.i("Deleting shared file: %s", sf.getName());
                        sf.delete();
                    } else {
                        Timber.i("Retaining shared file: %s", sf.getName());
                    }
                }
            }
        }
    }

    private static class UriFile {
        public final Uri uri;
        public final File file;

        UriFile(Uri uri, File file) {
            this.uri = uri;
            this.file = file;
        }
    }

    /*
     * The offline map layers that are fully downloaded on this device
     */
    private List<Integer> getHeldOfflineLayers() {

        ArrayList<Integer> held = new ArrayList<>();
        try {
            OfflineLayerDownloader downloader = new OfflineLayerDownloader(httpInterface,
                    webCredentialsUtils, storagePathProvider, settingsProvider);
            for (OfflineLayer layer : OfflineLayerDownloader.getManifest(settingsProvider)) {
                if (downloader.isDownloaded(layer)) {
                    held.add(layer.id);
                }
            }
        } catch (Exception e) {
            Timber.e(e, "Failed to check downloaded offline layers");
        }
        return held;
    }

    /*
     * Save the offline map layers that the server has assigned to this user and schedule the
     * download.  If the organisation does not manage offline maps, or the user has no layers,
     * any layer files previously supplied by the server are removed.
     */
    private void updateOfflineLayers() {

        try {
            boolean enabled = tr.settings != null && tr.settings.ft_offline_maps;
            List<OfflineLayer> layers = enabled ? tr.offlineLayers : null;

            OfflineLayerDownloader.saveManifest(settingsProvider, layers);

            OfflineLayerDownloader downloader = new OfflineLayerDownloader(httpInterface,
                    webCredentialsUtils, storagePathProvider, settingsProvider);

            if (layers == null || layers.isEmpty()) {
                // Removes any files the server no longer supplies
                downloader.downloadAll(layers, null);
                OfflineLayerTaskSpec.cancel(scheduler);
            } else {
                OfflineLayerTaskSpec.schedule(scheduler);
            }
        } catch (Exception e) {
            Timber.e(e, "Failed to update offline layers");
        }
    }

    private void updateSettings () {
        if(tr.settings != null) {
            org.odk.collect.shared.settings.Settings settings = settingsProvider.getUnprotectedSettings();

            settings.save(ProjectKeys.KEY_SMAP_LOCATION_TRIGGER, tr.settings.ft_location_trigger);
            settings.save(ProjectKeys.KEY_SMAP_ODK_STYLE_MENUS, tr.settings.ft_odk_style_menus);
            settings.save(ProjectKeys.KEY_SMAP_ODK_INSTANCENAME, tr.settings.ft_specify_instancename);
            settings.save(ProjectKeys.KEY_SMAP_ODK_MARK_FINALIZED, tr.settings.ft_mark_finalized);
            settings.save(ProjectKeys.KEY_SMAP_PREVENT_DISABLE_TRACK, tr.settings.ft_prevent_disable_track);
            settings.save(ProjectKeys.KEY_SMAP_ENABLE_GEOFENCE, tr.settings.ft_enable_geofence == null || tr.settings.ft_enable_geofence.equals("on"));
            settings.save(ProjectKeys.KEY_SMAP_ODK_ADMIN_MENU, tr.settings.ft_admin_menu);
            settings.save(ProjectKeys.KEY_SMAP_ADMIN_SERVER_MENU, tr.settings.ft_server_menu);
            settings.save(ProjectKeys.KEY_SMAP_ADMIN_META_MENU, tr.settings.ft_meta_menu);
            settings.save(ProjectKeys.KEY_SMAP_EXIT_TRACK_MENU, tr.settings.ft_exit_track_menu);
            settings.save(ProjectKeys.KEY_SMAP_BG_STOP_MENU, tr.settings.ft_bg_stop_menu);
            settings.save(ProjectKeys.KEY_SMAP_REVIEW_FINAL, tr.settings.ft_review_final);
            settings.save(ProjectKeys.KEY_SMAP_FORCE_TOKEN, tr.settings.ft_force_token);
            settings.save(ProjectKeys.KEY_SMAP_OFFLINE_MAPS, tr.settings.ft_offline_maps);

            /*
             * Override the user trail setting if this is set from the server
             */
            LocationRegister lr = new LocationRegister();
            lr.set(settings, tr.settings.ft_send_location);

            /*
             * Override the autosend setting if this is set from the server
             */
            if(tr.settings.ft_send != null) {
                // Server version is 17.11+ or new setting has not been used
                if(tr.settings.ft_send.equals("off") || tr.settings.ft_send.equals("wifi_only") || tr.settings.ft_send.equals("wifi_and_cellular")) {
                    // Set the preference value using the server value and disable from local editing
                    settings.save(ProjectKeys.KEY_AUTOSEND, tr.settings.ft_send);
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_SYNC, true);
                } else {
                    // Leave the local settings as they are and enable for local editing
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_SYNC, false);
                }
            } else {
                // Support legacy servers / settings
                String autoSend = settings.getString(ProjectKeys.KEY_AUTOSEND);
                if (tr.settings.ft_send_wifi_cell) {
                    autoSend = "wifi_and_cellular";
                } else if (tr.settings.ft_send_wifi) {
                    autoSend = "wifi_only";
                }
                settings.save(ProjectKeys.KEY_AUTOSEND, autoSend);
                settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_SYNC, false);
            }

            /*
             * Override the GeoPoly Input Method setting if this is set from the server
             */
            if(tr.settings.ft_input_method != null && (tr.settings.ft_input_method.equals("pt")
                            || tr.settings.ft_input_method.equals("man")
                            || tr.settings.ft_input_method.equals("auto"))) {

                    // Set the preference value using the server value and disable from local editing
                    settings.save(ProjectKeys.KEY_SMAP_INPUT_METHOD, tr.settings.ft_input_method);
                    if(tr.settings.ft_input_method.equals("auto")) {
                        settings.save(ProjectKeys.KEY_SMAP_IM_RI, tr.settings.ft_im_ri);
                        settings.save(ProjectKeys.KEY_SMAP_IM_ACC, tr.settings.ft_im_acc);
                    }
            } else {
                settings.save(ProjectKeys.KEY_SMAP_INPUT_METHOD, "not set");
            }

            /*
             * Override the delete after send setting if this is set from the server
             */
            if(tr.settings.ft_delete != null) {
                if(tr.settings.ft_delete.equals("off")) {
                    settings.save(ProjectKeys.KEY_DELETE_AFTER_SEND, false);
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_DELETE, true);
                } else if(tr.settings.ft_delete.equals("on")) {
                    settings.save(ProjectKeys.KEY_DELETE_AFTER_SEND, true);
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_DELETE, true);
                } else {
                    // Leave the local settings as they are and enable for local editing
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_DELETE, false);
                }

            } else {
                // Support legacy servers / settings
                settings.save(ProjectKeys.KEY_DELETE_AFTER_SEND, tr.settings.ft_delete_submitted);
            }

            /*
             * Override the camera image size setting
             */
            if(tr.settings.ft_image_size != null) {
                if(!tr.settings.ft_image_size.equals("not set")) {
                    settings.save(ProjectKeys.KEY_IMAGE_SIZE, tr.settings.ft_image_size);
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_IMAGE_SIZE, true);
                } else {
                    // Leave the local settings as they are and enable for local editing
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_IMAGE_SIZE, false);
                }

            } else {
                // Leave the local settings as they are and enable for local editing
                settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_IMAGE_SIZE, false);
            }

            /*
             * Override the guidance setting
             */
            if(tr.settings.ft_guidance != null) {
                if(tr.settings.ft_guidance.equals("no")) {
                    settings.save(ProjectKeys.KEY_GUIDANCE_HINT, GuidanceHint.No.toString());
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_GUIDANCE, true);
                } else if(tr.settings.ft_guidance.equals("yes always")) {
                    settings.save(ProjectKeys.KEY_GUIDANCE_HINT, GuidanceHint.Yes.toString());
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_GUIDANCE, true);
                } else if(tr.settings.ft_guidance.equals("yes collapsed")) {
                    settings.save(ProjectKeys.KEY_GUIDANCE_HINT, GuidanceHint.YesCollapsed.toString());
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_GUIDANCE, true);
                } else {
                    // Leave the local settings as they are and enable for local editing
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_GUIDANCE, false);
                }
            }

            /*
             * Override the high resolution video
             */
            if(tr.settings.ft_high_res_video != null) {
                if(tr.settings.ft_high_res_video.equals("off")) {
                    settings.save(ProjectKeys.KEY_HIGH_RESOLUTION, false);
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_HIGH_RES_VIDEO, true);
                } else if(tr.settings.ft_high_res_video.equals("on")) {
                    settings.save(ProjectKeys.KEY_HIGH_RESOLUTION, true);
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_HIGH_RES_VIDEO, true);
                } else {
                    // Leave the local settings as they are and enable for local editing
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_HIGH_RES_VIDEO, false);
                }
            }

            /*
             * Set the password policy
             */
            settings.save(ProjectKeys.KEY_SMAP_PASSWORD_POLICY, String.valueOf(tr.settings.ft_pw_policy));

            /*
             * Override backward navigation setting
             */
            if(tr.settings.ft_backward_navigation != null) {
                if(tr.settings.ft_backward_navigation.equals("disable")) {
                    // Disable moving backwards
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_MOVING_BACKWARDS, false);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.ALLOW_OTHER_WAYS_OF_EDITING_FORM, false);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_EDIT_SAVED, false);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_SAVE_MID, false);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_JUMP_TO, false);
                    GeneralSharedPreferencesSmap.getInstance().save(ProjectKeys.KEY_CONSTRAINT_BEHAVIOR, ProjectKeys.CONSTRAINT_BEHAVIOR_ON_SWIPE);

                    AdminSharedPreferencesSmap.getInstance().getInstance().save(ProtectedProjectKeys.KEY_SMAP_OVERRIDE_MOVING_BACKWARDS, true);
                } else if(tr.settings.ft_backward_navigation.equals("enable")) {
                    // Enable moving backwards
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_MOVING_BACKWARDS, true);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.ALLOW_OTHER_WAYS_OF_EDITING_FORM, true);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_EDIT_SAVED, true);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_SAVE_MID, true);
                    AdminSharedPreferencesSmap.getInstance().save(ProtectedProjectKeys.KEY_JUMP_TO, true);
                    GeneralSharedPreferencesSmap.getInstance().save(ProjectKeys.KEY_CONSTRAINT_BEHAVIOR, ProjectKeys.CONSTRAINT_BEHAVIOR_ON_SWIPE);

                    AdminSharedPreferencesSmap.getInstance().getInstance().save(ProtectedProjectKeys.KEY_SMAP_OVERRIDE_MOVING_BACKWARDS, true);
                } else {
                    // Leave the local settings as they are and enable for local editing
                    AdminSharedPreferencesSmap.getInstance().getInstance().save(ProtectedProjectKeys.KEY_SMAP_OVERRIDE_MOVING_BACKWARDS, false);
                }
            } else {
                // Leave the local settings as they are and enable for local editing
                AdminSharedPreferencesSmap.getInstance().getInstance().save(ProtectedProjectKeys.KEY_SMAP_OVERRIDE_MOVING_BACKWARDS, false);
            }

            /*
             * Override the screen navigation setting
             */
            if(tr.settings.ft_navigation != null) {
                if(!tr.settings.ft_navigation.equals("not set")) {
                    settings.save(ProjectKeys.KEY_NAVIGATION, tr.settings.ft_navigation);
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_NAVIGATION, true);
                } else {
                    // Leave the local settings as they are and enable for local editing
                    settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_NAVIGATION, false);
                }

            } else {
                // Leave the local settings as they are and enable for local editing
                settings.save(ProjectKeys.KEY_SMAP_OVERRIDE_NAVIGATION, false);
            }

            /*
             * Record organisation settings
             */
            settings.save(ProjectKeys.KEY_SMAP_CURRENT_ORGANISATION, tr.current_org);
            settings.save(ProjectKeys.KEY_SMAP_ORGANISATIONS, tr.orgs);
        }
    }

    /*
     * Delete all organisation files other than the ones for the current organisation
     */
    private void cleanUpOrganisationFiles(String organsisation) {
        String source = Utilities.getSource();
        String currentOrg = (String) GeneralSharedPreferencesSmap.getInstance().get(ProjectKeys.KEY_SMAP_CURRENT_ORGANISATION);

        String sharedMediaPath = new StoragePathProvider().getDirPath(StorageSubdirectory.FORMS)  + File.separator + "smap_media";

        // 1. Delete all shared media except the current source
        Utilities.deleteRecursive(new File(sharedMediaPath), source);

        // 2. Delete all shared media except the current organisation
        Utilities.deleteRecursive(new File(sharedMediaPath + File.separator + source), currentOrg);
    }

    /*
     * Get a string which uniquely identifies a task or a case
     */
    private String getTaskCaseString(String taskType, long assId, String updateId) {
        taskType = (taskType == null) ? "xform" : taskType;
        updateId = (updateId == null) ? "none" : updateId;
        return taskType + "-" + assId + "-" + updateId;
    }

    /*
     * Return true if the task is already in the taskMap, that is it is present on the device
     */
    /*
     * smap - true if any instance on the device belongs to the assignment, including the copies made
     * for the next run of a repeating task (they do not carry the task's update id)
     */
    private boolean hasInstanceForAssignment(long assId) {
        try (Cursor c = Collect.getInstance().getContentResolver().query(
                InstanceProviderAPI.InstanceColumns.CONTENT_URI,
                new String[] {InstanceProviderAPI.InstanceColumns._ID},
                InstanceProviderAPI.InstanceColumns.T_ASS_ID + "=?",
                new String[] {String.valueOf(assId)}, null)) {
            return c != null && c.getCount() > 0;
        }
    }

    private TaskStatus getExistingTaskStatus(String taskType, long assId, String updateId) {
        return taskMap.get(getTaskCaseString(taskType, assId, updateId));
    }

}
