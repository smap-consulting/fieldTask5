/*
 * Copyright (C) 2014 Smap Consulting Pty Ltd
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

package au.smap.fieldTask.utilities;

import static org.odk.collect.android.provider.InstanceProviderAPI.InstanceColumns.T_TASK_STATUS;
import static org.odk.collect.android.utilities.FileUtils.LAST_SAVED_FILENAME;
import static org.odk.collect.android.utilities.FileUtils.STUB_XML;
import static org.odk.collect.android.utilities.FileUtils.write;
import static java.lang.StrictMath.abs;

import org.odk.collect.android.utilities.ApplicationConstants;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.location.Location;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.net.Uri;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import org.odk.collect.android.R;
import org.odk.collect.android.application.Collect;
import org.odk.collect.android.utilities.STFileUtils;
import org.odk.collect.android.utilities.WebCredentialsUtils;
import au.smap.fieldTask.dao.InstancesDao;
import au.smap.fieldTask.database.TaskResponseAssignment;
import org.odk.collect.forms.instances.Instance;
import au.smap.fieldTask.loaders.GeofenceEntry;
import au.smap.fieldTask.loaders.TaskEntry;
import org.odk.collect.openrosa.http.OpenRosaHttpInterface;
import org.odk.collect.settings.keys.ProjectKeys;
import org.odk.collect.android.external.InstanceProvider;
import org.odk.collect.android.provider.FormsProviderAPI;
import org.odk.collect.android.provider.InstanceProviderAPI;
import org.odk.collect.android.provider.InstanceProviderAPI.InstanceColumns;
import org.odk.collect.android.storage.StoragePathProvider;
import org.odk.collect.android.storage.StorageSubdirectory;
import au.smap.fieldTask.models.InstanceXML;
import au.smap.fieldTask.tasks.SmapRegisterForMessagingTask;
import org.odk.collect.android.utilities.FileUtils;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.Reader;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.Charset;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import javax.inject.Inject;

import timber.log.Timber;

public class Utilities {

    @Inject
    public OpenRosaHttpInterface httpInterface;

    @Inject
    public WebCredentialsUtils webCredentialsUtils;

    // Valid values for task status
    public static final String STATUS_T_ACCEPTED = "accepted";
    public static final String STATUS_T_REJECTED = "rejected";
    public static final String STATUS_T_COMPLETE = "complete";
    public static final String STATUS_T_SUBMITTED = "submitted";
    public static final String STATUS_T_CANCELLED = "cancelled";
    public static final String STATUS_T_CLOSED = "closed";
    public static final String STATUS_T_NEW = "new";

    // Valid values for is synced
    public static final String STATUS_SYNC_YES = "synchronized";
    public static final String STATUS_SYNC_NO = "not synchronized";

    public Utilities() {
        Collect.getInstance().getComponent().inject(this);
    }

    // Get the task source
    public static String getSource() {
        // Handle unit test case where Collect.getInstance() returns null
        Collect collectInstance = Collect.getInstance();
        if (collectInstance == null) {
            return "test"; // Default source for unit tests
        }

        org.odk.collect.settings.SettingsProvider settingsProvider =
            org.odk.collect.android.injection.DaggerUtils.getComponent(collectInstance).settingsProvider();
        org.odk.collect.shared.settings.Settings settings = settingsProvider.getUnprotectedSettings();

        String serverUrl = settings.getString(ProjectKeys.KEY_SERVER_URL);
        String source = STFileUtils.getSource(serverUrl);

        return source;
    }

    // smap TEMPORARY HACK: the ljss variant server moved from slos.gov.pg to ljss.smap.au.
    // Forms and instances downloaded against the old host keep source=slos.gov.pg and no
    // longer match the current source, so they are hidden and never submitted. Rewrite them
    // to the new source. Safe to run in any flavour as the old source only exists on ljss.
    // TODO remove once existing ljss devices have migrated.
    public static void migrateSource(String oldSource, String newSource) {
        Collect collectInstance = Collect.getInstance();
        if (collectInstance == null) {
            return;
        }
        try {
            ContentValues values = new ContentValues();
            values.put(InstanceColumns.SOURCE, newSource);
            int instances = collectInstance.getContentResolver().update(
                    InstanceColumns.CONTENT_URI, values,
                    InstanceColumns.SOURCE + " = ?", new String[]{oldSource});

            values = new ContentValues();
            values.put(FormsProviderAPI.FormsColumns.SOURCE, newSource);
            int forms = collectInstance.getContentResolver().update(
                    FormsProviderAPI.FormsColumns.CONTENT_URI, values,
                    FormsProviderAPI.FormsColumns.SOURCE + " = ?", new String[]{oldSource});

            if (instances > 0 || forms > 0) {
                Timber.i("Migrated source %s -> %s (%d instances, %d forms)",
                        oldSource, newSource, instances, forms);
            }
        } catch (Exception e) {
            Timber.e(e, "Failed to migrate source %s -> %s", oldSource, newSource);
        }
    }

    public static String getOrgMediaPath() {
        // Handle unit test case where Collect.getInstance() returns null
        Collect collectInstance = Collect.getInstance();
        if (collectInstance == null) {
            return ""; // Default empty path for unit tests
        }

        org.odk.collect.settings.SettingsProvider settingsProvider =
            org.odk.collect.android.injection.DaggerUtils.getComponent(collectInstance).settingsProvider();
        org.odk.collect.shared.settings.Settings settings = settingsProvider.getUnprotectedSettings();

        String source = getSource();
        String currentOrg = settings.getString(ProjectKeys.KEY_SMAP_CURRENT_ORGANISATION);
        return new StoragePathProvider().getDirPath(StorageSubdirectory.FORMS) + File.separator
                + "smap_media" + File.separator + source + File.separator + currentOrg;
    }

    public static TaskEntry getTaskWithIdOrPath(long id, String instancePath) {

        TaskEntry entry = null;

        // Get cursor
        String[] proj = {
                InstanceColumns._ID,
                InstanceColumns.T_TITLE,
                InstanceColumns.T_TASK_STATUS,
                InstanceColumns.T_TASK_TYPE,
                InstanceColumns.T_REPEAT,
                InstanceColumns.T_SCHED_START,
                InstanceColumns.T_SCHED_FINISH,
                InstanceColumns.T_ADDRESS,
                InstanceColumns.FORM_PATH,
                InstanceColumns.JR_FORM_ID,
                InstanceColumns.INSTANCE_FILE_PATH,
                InstanceColumns.SCHED_LON,
                InstanceColumns.SCHED_LAT,
                InstanceColumns.ACT_LON,
                InstanceColumns.ACT_LAT,
                InstanceColumns.T_SHOW_DIST,
                InstanceColumns.T_ACT_FINISH,
                InstanceColumns.T_IS_SYNC,
                InstanceColumns.T_ASS_ID,
                InstanceColumns.T_LOCATION_TRIGGER,
                InstanceColumns.UUID

        };

        String selectClause;
        String[] selectionArgs;
        if (instancePath != null) {
            selectClause = InstanceColumns.INSTANCE_FILE_PATH + " = ?";
            selectionArgs = new String[]{instancePath};
        } else {
            selectClause = InstanceColumns._ID + " = ?";
            selectionArgs = new String[]{String.valueOf(id)};
        }

        final ContentResolver resolver = Collect.getInstance().getContentResolver();
        Cursor c = resolver.query(InstanceColumns.CONTENT_URI, proj, selectClause, selectionArgs, null);

        try {
            c.moveToFirst();
            DateFormat dFormat = DateFormat.getDateTimeInstance();

            entry = new TaskEntry();

            entry.type = "task";
            entry.taskType = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_TASK_TYPE));
            entry.id = c.getLong(c.getColumnIndexOrThrow(InstanceColumns._ID));
            entry.name = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_TITLE));
            entry.taskStatus = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_TASK_STATUS));
            entry.repeat = (c.getInt(c.getColumnIndexOrThrow(InstanceColumns.T_REPEAT)) > 0);
            entry.taskStart = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_SCHED_START));
            entry.taskFinish = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_SCHED_FINISH));
            entry.taskAddress = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_ADDRESS));
            entry.taskForm = c.getString(c.getColumnIndexOrThrow(InstanceColumns.FORM_PATH));
            entry.jrFormId = c.getString(c.getColumnIndexOrThrow(InstanceColumns.JR_FORM_ID));
            entry.instancePath = c.getString(c.getColumnIndexOrThrow(InstanceColumns.INSTANCE_FILE_PATH));
            entry.schedLon = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.SCHED_LON));
            entry.schedLat = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.SCHED_LAT));
            entry.showDist = c.getInt(c.getColumnIndexOrThrow(InstanceColumns.T_SHOW_DIST));
            entry.actLon = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.ACT_LON));
            entry.actLat = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.ACT_LAT));
            entry.actFinish = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_ACT_FINISH));
            entry.isSynced = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_IS_SYNC));
            entry.locationTrigger = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_LOCATION_TRIGGER));
            entry.uuid = c.getString(c.getColumnIndexOrThrow(InstanceColumns.UUID));

        } catch (Exception e) {
            Timber.i("Get task with ID or path: ID: %d Path: %s", id, instancePath);
            Timber.e(e);
        } finally {
            if (c != null) {
                try {
                    c.close();
                } catch (Exception e) {
                    // ignore
                }
            }
        }

        return entry;
    }

    public static void duplicateTask(String originalInstancePath, String newInstancePath, TaskEntry entry) {


        try {

            ContentValues values = new ContentValues();
            values.put(InstanceColumns.T_TITLE, entry.name);
            values.put(InstanceColumns.DISPLAY_NAME, entry.displayName);
            values.put(InstanceColumns.T_TASK_STATUS, entry.taskStatus);
            values.put(InstanceColumns.T_TASK_TYPE, entry.taskType);
            // smap - the copy is a new, unfilled instance: ODK status incomplete and editable, otherwise
            // the form opener treats it as encrypted and refuses to open the repeat a second time
            values.put(InstanceColumns.STATUS, Instance.STATUS_INCOMPLETE);
            values.put(InstanceColumns.CAN_EDIT_WHEN_COMPLETE, Boolean.toString(true));
            values.put(InstanceColumns.T_REPEAT, true);     // Duplicated task should also be a repeat
            values.put(InstanceColumns.T_SCHED_START, entry.taskStart);
            values.put(InstanceColumns.T_SCHED_FINISH, entry.taskFinish);
            values.put(InstanceColumns.T_ADDRESS, entry.taskAddress);
            values.put(InstanceColumns.FORM_PATH, entry.taskForm);
            values.put(InstanceColumns.JR_FORM_ID, entry.jrFormId);
            values.put(InstanceColumns.JR_VERSION, entry.formVersion);
            values.put(InstanceColumns.INSTANCE_FILE_PATH, new StoragePathProvider().getInstanceDbPath(newInstancePath));    // Set the new path
            values.put(InstanceColumns.SCHED_LON, entry.schedLon);
            values.put(InstanceColumns.SCHED_LAT, entry.schedLat);
            values.put(InstanceColumns.SOURCE, entry.source);
            values.put(InstanceColumns.T_LOCATION_TRIGGER, entry.locationTrigger);
            values.put(InstanceColumns.T_ASS_ID, entry.assId);

            final ContentResolver resolver = Collect.getInstance().getContentResolver();
            resolver.insert(InstanceColumns.CONTENT_URI, values);

            // Update the existing task and set it to a non repeat in case the user exits out without saving
            Uri initialUri = Uri.withAppendedPath(InstanceProviderAPI.InstanceColumns.CONTENT_URI, String.valueOf(entry.id));

            values = new ContentValues();
            values.put(InstanceColumns.T_REPEAT, 0);
            values.put(InstanceColumns.STATUS, Instance.STATUS_INCOMPLETE);

            Collect.getInstance().getContentResolver().update(initialUri, values, null, null);

        } catch (Exception e) {
            e.printStackTrace();
        }

    }

    /**
     * Common routine to download an instance XML document including any attachments
     * <p>
     * Smap Specific
     *
     * @param file        the final file
     * @param downloadUrl the url to get the contents from.
     * @throws Exception
     */
    public void downloadInstanceFile(File file, String downloadUrl, String serverUrl, String formId, int version) throws Exception {

        String t = "DownloadInstanceFile";

        URI uri;
        try {
            // assume the downloadUrl is escaped properly
            URL url = new URL(downloadUrl);
            uri = url.toURI();
        } catch (MalformedURLException e) {
            e.printStackTrace();
            throw e;
        } catch (URISyntaxException e) {
            e.printStackTrace();
            throw e;
        }

        InputStream is = httpInterface.executeGetRequest(uri, null, webCredentialsUtils.getCredentials(uri)).getInputStream();


        try {

            // Create instance object
            Gson gson = new GsonBuilder().setDateFormat("yyyy-MM-dd hh:mm").create();

            OutputStream os = null;
            try {

                Reader isReader = new InputStreamReader(is);

                os = new FileOutputStream(file);
                byte buf[] = new byte[4096];
                int len;

                if (version < 1) {
                    while ((len = is.read(buf)) > 0) {
                        os.write(buf, 0, len);
                    }
                } else {
                    InstanceXML instance = gson.fromJson(isReader, InstanceXML.class);

                    os.write(instance.instanceStrToEdit.getBytes());

                    if (instance.paths != null && instance.paths.size() > 0) {
                        for (String media : instance.paths) {
                            SmapInfoDownloader fd = new SmapInfoDownloader();
                            String mediaUrl = serverUrl + "/" + media;
                            int idx = media.lastIndexOf('/');
                            String mediaName = null;
                            if (idx > -1) {
                                mediaName = media.substring(idx + 1);
                            }
                            String mediaPath = file.getParent() + "/" + mediaName;
                            try {
                                // assume the downloadUrl is escaped properly
                                URL url = new URL(mediaUrl);
                                uri = url.toURI();
                            } catch (Exception e) {
                                e.printStackTrace();
                                throw e;
                            }
                            InputStream isMedia = httpInterface.executeGetRequest(uri, null, webCredentialsUtils.getCredentials(uri)).getInputStream();
                            try {
                                File f = new File(mediaPath);
                                fd.downloadFile(f, isMedia, mediaUrl);
                            } catch (Exception e) {
                                e.printStackTrace();
                            }
                        }
                    } else if (instance.files != null && instance.files.size() > 0) {       // Deprecate instance.files
                        for (String media : instance.files) {
                            SmapInfoDownloader fd = new SmapInfoDownloader();
                            String mediaUrl = serverUrl + "/attachments/" +
                                    formId + "/" + media;
                            String mediaPath = file.getParent() + "/" + media;
                            try {
                                // assume the downloadUrl is escaped properly
                                URL url = new URL(mediaUrl);
                                uri = url.toURI();
                            } catch (Exception e) {
                                e.printStackTrace();
                                throw e;
                            }
                            InputStream isMedia = httpInterface.executeGetRequest(uri, null, webCredentialsUtils.getCredentials(uri)).getInputStream();
                            try {
                                File f = new File(mediaPath);
                                fd.downloadFile(f, isMedia, mediaUrl);
                            } catch (Exception e) {
                                e.printStackTrace();
                            }
                        }
                    }
                }

                os.flush();


            } finally {
                if (os != null) {
                    try {
                        os.close();
                    } catch (Exception e) {
                    }
                }
                if (is != null) {
                    try {
                        // ensure stream is consumed...
                        final long count = 1024L;
                        while (is.skip(count) == count)
                            ;
                    } catch (Exception e) {
                        // no-op
                    }
                    try {
                        is.close();
                    } catch (Exception e) {
                    }
                }
            }
        } catch (Exception e) {
            Timber.e(e.toString());
            // silently retry unless this is the last attempt,
            // in which case we rethrow the exception.

            FileUtils.deleteAndReport(file);


            throw e;
        }

    }

    /*
     * Get formIds for all active forms in the DB.
     * Instances whose formId is NOT in this set are orphans.
     */
    public static Set<String> getActiveFormIds() {
        Set<String> activeIds = new HashSet<>();
        String[] proj = {
                FormsProviderAPI.FormsColumns.JR_FORM_ID
        };
        try (Cursor c = Collect.getInstance().getContentResolver().query(
                FormsProviderAPI.FormsColumns.CONTENT_URI, proj, null, null, null)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String formId = c.getString(c.getColumnIndexOrThrow(FormsProviderAPI.FormsColumns.JR_FORM_ID));
                    activeIds.add(formId);
                }
            }
        } catch (Exception e) {
            Timber.e(e, "Error getting active form ids");
        }
        return activeIds;
    }

    /*
     * Get current tasks
     *  set recalculateGeofences to false if the data has not changed and location has not changed (For example the filter has been changed)
     *  set useGeofenceFilter to true if you want to filter out tasks which show distance is less than the distance of the user to the task
     */
    public static void getTasks(
            ArrayList<TaskEntry> tasks,
            boolean all_non_synchronised,
            int sortOrder,
            String filter,
            boolean serverOnly,
            boolean useGeofenceFilter,
            boolean getDeletedTasks) {

        // Get cursor
        String[] proj = {
                InstanceColumns._ID,
                InstanceColumns.T_TITLE,
                InstanceColumns.DISPLAY_NAME,
                InstanceColumns.T_TASK_STATUS,
                InstanceColumns.T_TASK_TYPE,
                InstanceColumns.T_TASK_COMMENT,
                InstanceColumns.T_REPEAT,
                InstanceColumns.T_SCHED_START,
                InstanceColumns.T_SCHED_FINISH,
                InstanceColumns.T_ADDRESS,
                InstanceColumns.FORM_PATH,
                InstanceColumns.JR_FORM_ID,
                InstanceColumns.JR_VERSION,
                InstanceColumns.INSTANCE_FILE_PATH,
                InstanceColumns.SCHED_LON,
                InstanceColumns.SCHED_LAT,
                InstanceColumns.ACT_LON,
                InstanceColumns.ACT_LAT,
                InstanceColumns.T_SHOW_DIST,
                InstanceColumns.T_ACT_FINISH,
                InstanceColumns.T_IS_SYNC,
                InstanceColumns.T_ASS_ID,
                InstanceColumns.UUID,
                InstanceColumns.SOURCE,
                InstanceColumns.T_LOCATION_TRIGGER,
                InstanceColumns.T_UPDATEID,
                InstanceColumns.T_TASK_SRV_ID,
                InstanceColumns.T_ASSIGNEE,
                InstanceColumns.T_UPLOAD_TIME
        };

        String selectClause;
        if (all_non_synchronised) {
            selectClause = "(lower(" + InstanceColumns.SOURCE + ") = ?" +
                    " or " + InstanceColumns.SOURCE + " = 'local')" +
                    " and (" + InstanceColumns.T_IS_SYNC + " = ? or " + InstanceColumns.T_TASK_TYPE + " = 'case' ) ";
        } else {
            selectClause = "(lower(" + InstanceColumns.SOURCE + ") = ?" +
                    " or " + InstanceColumns.SOURCE + " = 'local')" +
                    " and (" + InstanceColumns.T_TASK_STATUS + " != ? or " + InstanceColumns.T_TASK_STATUS + " is null)";
        }
        if (!getDeletedTasks) {
            selectClause += " and (" + InstanceColumns.DELETED_DATE + " is null or "
                    + InstanceColumns.T_TASK_STATUS + " = 'submitted')";    // Show submitted tasks even if deleted
        }

        if (serverOnly) {
            selectClause += "and " + InstanceColumns.T_ASS_ID + " is not null ";
        }

        ArrayList<String> selectArgsList = new ArrayList<>();

        selectArgsList.add(Utilities.getSource());
        if (all_non_synchronised) {
            selectArgsList.add(Utilities.STATUS_SYNC_NO);
        } else {
            selectArgsList.add(Utilities.STATUS_T_CLOSED);
        }

        if (filter.trim().length() > 0) {
            selectClause += " and " + InstanceColumns.T_TITLE + " LIKE ?";
            selectArgsList.add("%" + filter + "%");
        }
        String[] selectArgs = new String[selectArgsList.size()];
        selectArgs = selectArgsList.toArray(selectArgs);

        // Get active form keys to detect orphan instances
        Set<String> activeFormIds = getActiveFormIds();

        // Set up geofencing

        try (Cursor c = Collect.getInstance().getContentResolver().query(
                InstanceColumns.CONTENT_URI,
                proj,
                selectClause,
                selectArgs,
                getTaskSortOrderExpr(sortOrder)
        )) {
            Location collectLocation = Collect.getInstance().getLocation();
            final Location location = collectLocation != null ? collectLocation
                    : new SystemLocationProvider(Collect.getInstance()).getLastLocation();
            ArrayList<GeofenceEntry> geofences = new ArrayList<>();

            c.moveToFirst();
            while (!c.isAfterLast()) {

                TaskEntry entry = new TaskEntry();

                entry.type = "task";
                entry.taskType = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_TASK_TYPE));
                entry.readOnly = "reference".equals(entry.taskType);    // References open read only
                entry.name = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_TITLE));
                entry.displayName = c.getString(c.getColumnIndexOrThrow(InstanceColumns.DISPLAY_NAME));
                entry.taskStatus = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_TASK_STATUS));
                entry.taskComment = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_TASK_COMMENT));
                entry.repeat = (c.getInt(c.getColumnIndexOrThrow(InstanceColumns.T_REPEAT)) > 0);
                entry.taskStart = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_SCHED_START));
                entry.taskFinish = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_SCHED_FINISH));
                entry.taskAddress = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_ADDRESS));
                entry.taskForm = c.getString(c.getColumnIndexOrThrow(InstanceColumns.FORM_PATH));
                entry.jrFormId = c.getString(c.getColumnIndexOrThrow(InstanceColumns.JR_FORM_ID));
                entry.formVersion = c.getInt(c.getColumnIndexOrThrow(InstanceColumns.JR_VERSION));
                entry.instancePath = c.getString(c.getColumnIndexOrThrow(InstanceColumns.INSTANCE_FILE_PATH));
                entry.id = c.getLong(c.getColumnIndexOrThrow(InstanceColumns._ID));
                entry.schedLon = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.SCHED_LON));
                entry.schedLat = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.SCHED_LAT));
                entry.actLon = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.ACT_LON));
                entry.actLat = c.getDouble(c.getColumnIndexOrThrow(InstanceColumns.ACT_LAT));
                entry.showDist = c.getInt(c.getColumnIndexOrThrow(InstanceColumns.T_SHOW_DIST));
                entry.actFinish = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_ACT_FINISH));
                entry.isSynced = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_IS_SYNC));
                entry.assId = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_ASS_ID));
                entry.uuid = c.getString(c.getColumnIndexOrThrow(InstanceColumns.UUID));
                entry.source = c.getString(c.getColumnIndexOrThrow(InstanceColumns.SOURCE));
                entry.locationTrigger = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_LOCATION_TRIGGER));
                entry.updateId = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_UPDATEID));
                entry.taskId = c.getInt(c.getColumnIndexOrThrow(InstanceColumns.T_TASK_SRV_ID));
                entry.assignee = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_ASSIGNEE));
                entry.uploadTime = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_UPLOAD_TIME));
                entry.formDeleted = !activeFormIds.contains(entry.jrFormId);

                // smap - delete orphan tasks that were downloaded from server but never opened
                if (entry.formDeleted && entry.assId > 0 && !new File(entry.instancePath).exists()) {
                    Timber.i("Deleting unmodified orphan task: %s (assId=%d)", entry.name, entry.assId);
                    Collect.getInstance().getContentResolver().delete(
                            Uri.withAppendedPath(InstanceColumns.CONTENT_URI, String.valueOf(entry.id)),
                            null, null);
                    c.moveToNext();
                    continue;
                }

                if (useGeofenceFilter && location != null) {
                    if (entry.showDist > 0 && entry.schedLat != 0.0 && entry.schedLon != 0.0) {

                        Location taskLocation = new Location("");
                        taskLocation.setLatitude(entry.schedLat);
                        taskLocation.setLongitude(entry.schedLon);

                        float distance = location.distanceTo(taskLocation);

                        /*
                         * Do a quick check on latitude before the slower check on longitude
                         */
                        GeofenceEntry gfe = new GeofenceEntry(entry.showDist, taskLocation);
                        double yDistance = abs(location.getLatitude() - gfe.location.getLatitude()) * 111111.1;     // lattitude difference in meters
                        if (yDistance < entry.showDist) {            // rough check
                            if (distance < entry.showDist) {        // detailed check
                                tasks.add(entry);
                                gfe.in = true;
                            }
                        }

                        geofences.add(gfe);
                    } else {
                        tasks.add(entry);
                    }
                } else {
                    tasks.add(entry);
                }

                c.moveToNext();
            }
            Collect.getInstance().setGeofences(geofences);

            if (sortOrder == ApplicationConstants.SortingOrder.BY_DISTANCE_ASC || sortOrder == ApplicationConstants.SortingOrder.BY_DISTANCE_DESC) {
                if (location != null) {
                    Collections.sort(tasks, (t1, t2) -> {
                        Location location1 = new Location("");
                        Location location2 = new Location("");
                        location1.setLatitude(t1.schedLat);
                        location1.setLongitude(t1.schedLon);
                        location2.setLatitude(t2.schedLat);
                        location2.setLongitude(t2.schedLon);

                        float distanceFromTask1 = location.distanceTo(location1);
                        float distanceFromTask2 = location.distanceTo(location2);

                        switch (sortOrder) {
                            case ApplicationConstants.SortingOrder.BY_DISTANCE_ASC:
                                return (int) (distanceFromTask1 - distanceFromTask2);
                            case ApplicationConstants.SortingOrder.BY_DISTANCE_DESC:
                                return (int) (distanceFromTask2 - distanceFromTask1);
                            default:
                                throw new IllegalStateException("must be one of BY_DISTANCE_ASC or BY_DISTANCE_DESC");
                        }
                    });
                }
            }

        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    /*
     * Mark closed any tasks with the matching status
     * Only mark closed if the task status has been successfully synchronised with the server or
     * it is a local task
     */
    public static int markClosedTasksWithStatus(String status) {

        Uri dbUri = InstanceColumns.CONTENT_URI;

        String selectClause = InstanceColumns.T_TASK_STATUS + " = ? and "
                + InstanceColumns.SOURCE + " = ? and "
                + "(" + InstanceColumns.T_IS_SYNC + " = ? or "
                + InstanceColumns.T_ASS_ID + " is null)";           // Local task

        String[] selectArgs = {"", "", ""};
        selectArgs[0] = status;
        selectArgs[1] = Utilities.getSource();
        selectArgs[2] = Utilities.STATUS_SYNC_YES;

        ContentValues cv = new ContentValues();
        cv.put(T_TASK_STATUS, Utilities.STATUS_T_CLOSED);
        return Collect.getInstance().getContentResolver().update(dbUri, cv, selectClause, selectArgs);
    }

    /*
     * Reject any tasks with that are not in the array of assignment identifiers
     * This can be used to remove tasks that have been removed from the server
     * (Do not reject repeating tasks?????? is this comment valid)
     */
    public static int rejectObsoleteTasks(List<TaskResponseAssignment> assignmentsToKeep) {

        List<TaskResponseAssignment> tasksToKeep = new ArrayList<>();

        if (assignmentsToKeep != null && assignmentsToKeep.size() > 0) {
            for (TaskResponseAssignment ta : assignmentsToKeep) {
                if (ta.task.type != null && !ta.task.type.equals("case")) {
                    tasksToKeep.add(ta);
                }
            }
        }

        Uri dbUri = InstanceColumns.CONTENT_URI;
        int nIds = 0;
        if (tasksToKeep != null) {
            nIds = tasksToKeep.size();
        }

        String[] selectArgs = new String[nIds + 1];
        selectArgs[0] = Utilities.getSource();

        StringBuffer selectClause = new StringBuffer(InstanceColumns.T_ASS_ID + " is not null and " + InstanceColumns.SOURCE + " = ?");
        selectClause.append(" and " + InstanceColumns.DELETED_DATE + " is null");
        selectClause.append(" and " + InstanceColumns.T_TASK_TYPE + " != 'case'");

        // Only reject tasks that are still active
        selectClause.append(" and (" + InstanceColumns.T_TASK_STATUS + " == '" + STATUS_T_ACCEPTED + "' " +
                " or " + InstanceColumns.T_TASK_STATUS + " == '" + STATUS_T_NEW + "' ) ");

        if (nIds > 0) {
            selectClause.append(" and " + InstanceColumns.T_ASS_ID + " not in (");
            for (int i = 0; i < nIds; i++) {
                if (i > 0) {
                    selectClause.append(",");
                }
                selectClause.append("?");
                selectArgs[i + 1] = String.valueOf(tasksToKeep.get(i).assignment.assignment_id);
            }
            selectClause.append(")");
        }

        ContentValues cv = new ContentValues();
        cv.put(T_TASK_STATUS, Utilities.STATUS_T_REJECTED);

        return Collect.getInstance().getContentResolver().update(dbUri, cv, selectClause.toString(), selectArgs);
    }

    /*
     * Delete any cases and references no longer assigned to this user.
     * Both are removed the same way: when a survey becomes inaccessible the server stops
     * sending its cases and references, so any held on the phone that are not in the
     * assignment list are cancelled (which hides them and closes them on the next refresh).
     * The status is not flagged for sync, so the record is left untouched on the server -
     * the change can be temporary (e.g. the user changed organisation).
     */
    public static void deleteUnassignedCases(List<TaskResponseAssignment> assignmentsToKeep) {
        cancelUnassignedRecords(assignmentsToKeep, "case");
        cancelUnassignedRecords(assignmentsToKeep, "reference");
    }

    private static void cancelUnassignedRecords(List<TaskResponseAssignment> assignmentsToKeep, String taskType) {

        List<TaskResponseAssignment> toKeep = new ArrayList<>();

        if (assignmentsToKeep != null && !assignmentsToKeep.isEmpty()) {
            for (TaskResponseAssignment ta : assignmentsToKeep) {
                if (ta.task.type != null && ta.task.type.equals(taskType)) {
                    toKeep.add(ta);
                }
            }
        }

        Uri dbUri = InstanceColumns.CONTENT_URI;

        StringBuilder where = new StringBuilder(InstanceColumns.T_TASK_TYPE + " = ? and "
                + InstanceColumns.SOURCE + " = ?");
        where.append(" and " + InstanceColumns.DELETED_DATE + " is null");
        where.append(" and " + T_TASK_STATUS + " != ?");

        String[] whereArgs = new String[toKeep.size() + 3];
        int idx = 0;
        whereArgs[idx++] = taskType;
        whereArgs[idx++] = Utilities.getSource();
        whereArgs[idx++] = Utilities.STATUS_T_CLOSED;
        if (toKeep.size() > 0) {
            where.append(" and " + InstanceColumns.T_UPDATEID + " not in (");
            for (int i = 0; i < toKeep.size(); i++) {
                if (i > 0) {
                    where.append(",");
                }
                where.append("?");
                whereArgs[idx++] = toKeep.get(i).task.update_id;
            }
            where.append(")");
        }

        String obsoleteUpdateId;
        Cursor c = null;
        try {
            c = Collect.getInstance().getContentResolver().query(dbUri, null, where.toString(), whereArgs, null);
            if (c != null && c.getCount() > 0) {
                c.moveToFirst();
                do {
                    obsoleteUpdateId = c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_UPDATEID));
                    markOldRecordCancelled(obsoleteUpdateId, taskType);
                } while (c.moveToNext());
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }
    }

    /*
     * Mark the task as synchronised
     */
    public static void setTaskSynchronized(Long id) {

        Uri taskUri = Uri.withAppendedPath(InstanceColumns.CONTENT_URI, id.toString());

        ContentValues values = new ContentValues();
        values.put(InstanceColumns.T_IS_SYNC, STATUS_SYNC_YES);

        Collect.getInstance().getContentResolver().update(taskUri, values, null, null);

    }

    /*
     * Mark the status of a task
     */
    public static void setStatusForTask(Long id, String status, String reason) {

        Uri taskUri = Uri.withAppendedPath(InstanceColumns.CONTENT_URI, id.toString());

        ContentValues values = new ContentValues();
        values.put(InstanceColumns.T_TASK_STATUS, status);
        values.put(InstanceColumns.T_TASK_COMMENT, reason);
        values.put(InstanceColumns.T_IS_SYNC, Utilities.STATUS_SYNC_NO);

        Collect.getInstance().getContentResolver().update(taskUri, values, null, null);

    }

    /*
     * Delete rejected tasks (that have not already been deleted)
     */
    public static void deleteRejectedTasks() {

        Uri dbUri = InstanceColumns.CONTENT_URI;

        String where = InstanceColumns.T_TASK_STATUS + " = 'rejected' and "
                + InstanceColumns.SOURCE + " = ? and "
                + InstanceColumns.DELETED_DATE + " is null";

        String[] whereArgs = {""};
        whereArgs[0] = Utilities.getSource();

        InstanceProvider ip = new InstanceProvider();

        Cursor c = null;
        try {
            c = Collect.getInstance().getContentResolver().query(dbUri, null, where, whereArgs, null);
            if (c != null && c.getCount() > 0) {
                c.moveToFirst();
                do {
                    String instanceFile = c.getString(
                            c.getColumnIndexOrThrow(InstanceColumns.INSTANCE_FILE_PATH));
                    File instanceDir = (new File(instanceFile)).getParentFile();
                    if(instanceDir != null) {
                        ip.deleteAllFilesInDirectory(instanceDir);
                    }

                } while (c.moveToNext());
            }
        } finally {
            if (c != null) {
                c.close();
            }
        }

        // Set the deleted date in the instance table
        ContentValues cv = new ContentValues();
        cv.put(InstanceColumns.DELETED_DATE, System.currentTimeMillis());
        Collect.getInstance().getContentResolver().update(dbUri, cv, where, whereArgs);

    }

    /*
     * Clean out history from the instances table that is older than 6 months
     */
    public static void cleanHistory() {

        Uri dbUri = InstanceColumns.CONTENT_URI;

        String selectClause = InstanceColumns.DELETED_DATE + " is not null and "
                + "datetime(" + InstanceColumns.DELETED_DATE
                + " / 1000, 'unixepoch') <  datetime('now','-6 months')";

        Collect.getInstance().getContentResolver().delete(dbUri, selectClause, null);
    }

    /*
     * Mark a case or reference cancelled. The status is not flagged for sync so the record
     * is hidden/closed locally but left in place on the server.
     */
    public static void markOldRecordCancelled(String updateId, String taskType) {

        Uri dbUri = InstanceColumns.CONTENT_URI;

        String selectClause = InstanceColumns.T_TASK_TYPE + " = ? and "
                + InstanceColumns.DELETED_DATE + " is null and "
                + InstanceColumns.T_UPDATEID + " = ? and "
                + InstanceColumns.SOURCE + " = ?";

        ArrayList<String> selectArgsList = new ArrayList<>();
        selectArgsList.add(taskType);
        selectArgsList.add(updateId);
        selectArgsList.add(Utilities.getSource());
        String[] selectArgs = new String[selectArgsList.size()];
        selectArgs = selectArgsList.toArray(selectArgs);

        ContentValues cv = new ContentValues();
        cv.put(T_TASK_STATUS, Utilities.STATUS_T_CANCELLED);

        Collect.getInstance().getContentResolver().update(dbUri, cv, selectClause, selectArgs);
    }

    /*
     * Delete the previous copy of a case that has been replaced
     */
    /*
     * Repair tasks that were relabelled as a case or reference.  A task for the same record as a case
     * had its type overwritten by the case, so it never matched on refresh and was downloaded again
     * each time.  Cases and references always have assignment id 0, so any other is a task.
     */
    public static int repairRelabelledTasks() {
        String selectClause = "(" + InstanceColumns.T_TASK_TYPE + " = 'case' or "
                + InstanceColumns.T_TASK_TYPE + " = 'reference') and "
                + InstanceColumns.T_ASS_ID + " != 0 and "
                + InstanceColumns.SOURCE + " = ?";
        ContentValues values = new ContentValues();
        values.put(InstanceColumns.T_TASK_TYPE, "xform");
        return Collect.getInstance().getContentResolver().update(InstanceColumns.CONTENT_URI, values,
                selectClause, new String[] { Utilities.getSource() });
    }

    /*
     * Remove extra copies of a task left on the phone by the relabelling above, so each task is held once.
     * Repeating tasks legitimately have several copies and are left alone.  The copy changed most recently
     * is kept, and another copy is only removed if it is still incomplete, so no finalized or sent work is lost.
     */
    public static int removeDuplicateTasks() {
        String[] proj = {
                InstanceColumns._ID,
                InstanceColumns.T_ASS_ID,
                InstanceColumns.T_UPDATEID,
                InstanceColumns.STATUS,
                InstanceColumns.LAST_STATUS_CHANGE_DATE
        };
        String selectClause = InstanceColumns.T_ASS_ID + " != 0 and "
                + InstanceColumns.T_TASK_TYPE + " = 'xform' and "
                + InstanceColumns.DELETED_DATE + " is null and "
                + "(" + InstanceColumns.T_REPEAT + " is null or " + InstanceColumns.T_REPEAT + " = 0) and "
                + InstanceColumns.SOURCE + " = ?";
        String sortOrder = InstanceColumns.LAST_STATUS_CHANGE_DATE + " desc, " + InstanceColumns._ID + " asc";

        HashMap<String, Long> kept = new HashMap<>();
        ArrayList<Long> toDelete = new ArrayList<>();
        try (Cursor c = Collect.getInstance().getContentResolver().query(InstanceColumns.CONTENT_URI, proj,
                selectClause, new String[] { Utilities.getSource() }, sortOrder)) {
            if (c != null) {
                while (c.moveToNext()) {
                    String key = c.getLong(c.getColumnIndexOrThrow(InstanceColumns.T_ASS_ID)) + "-"
                            + c.getString(c.getColumnIndexOrThrow(InstanceColumns.T_UPDATEID));
                    long id = c.getLong(c.getColumnIndexOrThrow(InstanceColumns._ID));
                    if (!kept.containsKey(key)) {
                        kept.put(key, id);      // The first is the most recently changed
                    } else if (Instance.STATUS_INCOMPLETE.equals(c.getString(c.getColumnIndexOrThrow(InstanceColumns.STATUS)))) {
                        toDelete.add(id);
                    }
                }
            }
        }

        for (Long id : toDelete) {
            Collect.getInstance().getContentResolver().delete(InstanceColumns.CONTENT_URI,
                    InstanceColumns._ID + " = ?", new String[] { String.valueOf(id) });
        }
        return toDelete.size();
    }

    public static void deleteOldCase(String updateId) {

        Uri dbUri = InstanceColumns.CONTENT_URI;

        // Match cases and references (both have assignment id 0 and a unique update id).  Including
        // 'reference' also clears any case row whose type was previously corrupted to 'reference'.
        String selectClause = "(" + InstanceColumns.T_TASK_TYPE + " = 'case' or "
                + InstanceColumns.T_TASK_TYPE + " = 'reference') and "
                + InstanceColumns.T_UPDATEID + " = ? and "
                + InstanceColumns.T_ASS_ID + " = 0 and "      // Not a task for the same record
                + InstanceColumns.SOURCE + " = ?";

        ArrayList<String> selectArgsList = new ArrayList<>();
        selectArgsList.add(updateId);
        selectArgsList.add(Utilities.getSource());
        String[] selectArgs = new String[selectArgsList.size()];
        selectArgs = selectArgsList.toArray(selectArgs);
        Collect.getInstance().getContentResolver().delete(dbUri, selectClause, selectArgs);
    }

    /*
     * Set the status for the provided assignment id
     */
    public static void setStatusForAssignment(long assId, String status) {

        Uri dbUri = InstanceColumns.CONTENT_URI;

        String selectClause = InstanceColumns.T_ASS_ID + " = " + assId + " and "
                + InstanceColumns.SOURCE + " = ?";

        String[] selectArgs = {""};
        selectArgs[0] = Utilities.getSource();

        ContentValues values = new ContentValues();
        values.put(InstanceColumns.T_TASK_STATUS, status);

        Collect.getInstance().getContentResolver().update(dbUri, values, selectClause, selectArgs);

    }

    /*
     * Update parameters for the provided assignment id
     */
    public static void updateParametersForAssignment(long assId, TaskResponseAssignment ta) {

        Uri dbUri = InstanceColumns.CONTENT_URI;

        String selectClause;
        String[] selectArgs;
        // Cases and references have an assignment id of 0, which is not unique.  Match on the
        // update id instead so we only update the one record - otherwise updating one case or
        // reference would overwrite the task type (and other parameters) of every other case
        // and reference on the phone.
        // A task can be for the same record as a case, so also require assignment id 0, otherwise the
        // task is relabelled as a case, no longer matches on the next refresh and is downloaded again
        if (assId == 0 && ta.task.update_id != null) {
            selectClause = InstanceColumns.T_UPDATEID + " = ? and "
                    + InstanceColumns.T_ASS_ID + " = 0 and "
                    + InstanceColumns.SOURCE + " = ?";
            selectArgs = new String[] { ta.task.update_id, Utilities.getSource() };
        } else {
            selectClause = InstanceColumns.T_ASS_ID + " = " + assId + " and "
                    + InstanceColumns.SOURCE + " = ?";
            selectArgs = new String[] { Utilities.getSource() };
        }

        ContentValues values = new ContentValues();
        if (ta.task.scheduled_at != null) {
            values.put(InstanceColumns.T_SCHED_START, ta.task.scheduled_at.getTime());
        }
        if (ta.task.scheduled_finish != null) {
            values.put(InstanceColumns.T_SCHED_FINISH, ta.task.scheduled_finish.getTime());
        }
        values.put(InstanceColumns.T_LOCATION_TRIGGER, ta.task.location_trigger);
        values.put(InstanceColumns.T_SHOW_DIST, ta.task.show_dist);
        values.put(InstanceColumns.T_HIDE, (ta.task.show_dist > 0) ? 1 : 0);

        values.put(InstanceColumns.T_TITLE, ta.task.title);
        values.put(InstanceColumns.T_ADDRESS, ta.task.address);
        values.put(InstanceColumns.T_LOCATION_TRIGGER, ta.task.location_trigger);
        values.put(InstanceColumns.T_TASK_TYPE, ta.task.type);   // smap ensure task type is updated for existing tasks
        values.put(InstanceColumns.T_ASSIGNEE, ta.task.assignee);   // smap keep reference assignee fresh

        // Add task geofence values
        values.put(InstanceColumns.T_SHOW_DIST, ta.task.show_dist);
        values.put(InstanceColumns.T_HIDE, (ta.task.show_dist > 0) ? 1 : 0);

        // Update target location
        if (ta.location != null && ta.location.geometry != null && ta.location.geometry.coordinates != null && ta.location.geometry.coordinates.length >= 1) {
            // Set the location of the task to the first coordinate pair
            String firstCoord = ta.location.geometry.coordinates[0];
            String[] fc = firstCoord.split(" ");
            if (fc.length > 1) {
                values.put(InstanceColumns.SCHED_LON, fc[0]);
                values.put(InstanceColumns.SCHED_LAT, fc[1]);
            }
            StringBuilder builder = new StringBuilder();
            for (String coord : ta.location.geometry.coordinates) {
                builder.append(coord);
                builder.append(",");
            }
            values.put(InstanceColumns.GEOMETRY, builder.toString());
            values.put(InstanceColumns.GEOMETRY_TYPE, ta.location.geometry.type);
        }

        Collect.getInstance().getContentResolver().update(dbUri, values, selectClause, selectArgs);

    }

    /*
     * Return true if the current task status allows it to be rejected
     */
    public static boolean canReject(String currentStatus) {
        boolean valid = false;
        if (currentStatus != null && currentStatus.equals(Utilities.STATUS_T_ACCEPTED)) {
            valid = true;
        } else if (currentStatus != null && currentStatus.equals(Utilities.STATUS_T_NEW)) {
            valid = true;
        }
        return valid;
    }

    /*
     * Return true if the current task status allows it to be restored
     */
    public static boolean canRestore(String currentStatus) {
        boolean valid = false;
        if (currentStatus != null && currentStatus.equals(Utilities.STATUS_T_REJECTED)) {
            valid = true;
        }
        return valid;
    }

    /*
     * Return true if the current task status allows it to be completed
     */
    public static boolean canComplete(String currentStatus, String taskType) {

        boolean valid = false;
        if (currentStatus != null && currentStatus.equals(STATUS_T_ACCEPTED)) {
            valid = true;
        } else if (taskType != null && taskType.equals("case")) {
            valid = true;
        }

        return valid;
    }

    /*
     * Return true if the current task status allows it to be accepted
     */
    public static boolean canAccept(String currentStatus) {
        boolean canAccept = false;
        if (currentStatus != null && currentStatus.equals(STATUS_T_NEW)) {
            canAccept = true;
        }

        return canAccept;
    }

    /*
     * Return true if the current task is submitted
     */
    public static boolean isSubmitted(String currentStatus) {
        boolean submitted = false;
        if (currentStatus != null && currentStatus.equals(STATUS_T_SUBMITTED)) {
            submitted = true;
        }

        return submitted;
    }

    /*
     * Return a count of unsubmitted results
     */
    public static int countFinalised() {

        String selection = InstanceColumns.SOURCE + "=? and (" + InstanceColumns.STATUS + "=? or " +
                InstanceColumns.STATUS + "=?)" +
                " and " + InstanceColumns.DELETED_DATE + " is null ";
        String selectionArgs[] = {
                Utilities.getSource(),
                Instance.STATUS_COMPLETE,
                Instance.STATUS_SUBMISSION_FAILED
        };

        Cursor c = null;
        int count = 0;
        try {
            c = Collect.getInstance().getContentResolver().query(InstanceColumns.CONTENT_URI, null, selection,
                    selectionArgs, null);

            if (c != null) {
                count = c.getCount();
            }

        } catch (Exception e) {
            e.printStackTrace();
        } finally {
            if (c != null) {
                c.close();
            }
        }
        return count;
    }

    /*
     * Return true if the current task is selfAssigned
     */
    public static boolean isSelfAssigned(String currentStatus) {
        boolean selfAssigned = false;
        if (currentStatus != null && currentStatus.equals(STATUS_T_NEW)) {
            selfAssigned = true;
        }

        return selfAssigned;
    }


    /*
     * Copy instance files to a new location
     */
    public static void copyInstanceFiles(String fromInstancePath, String toInstancePath, String formPath) {
        String fromFolderPath = fromInstancePath.substring(0, fromInstancePath.lastIndexOf('/'));   // InstancePaths are for the XML files
        String toFolderPath = toInstancePath.substring(0, toInstancePath.lastIndexOf('/'));   // InstancePaths are for the XML files

        File fromInstanceFolder = new File(fromFolderPath);
        File toInstanceFolder = new File(toFolderPath);
        toInstanceFolder.mkdir();
        File[] instanceFiles = fromInstanceFolder.listFiles();
        if (instanceFiles != null && instanceFiles.length > 0) {
            for (File f : instanceFiles) {
                try {
                    String fileName = f.getName();
                    if (fileName.endsWith("xml")) {
                        // Copy xml file to new instance path
                        File toFile = new File(toInstancePath);
                        org.apache.commons.io.FileUtils.copyFile(f, toFile, false);
                    } else {
                        // Copy attachments to new folder
                        org.apache.commons.io.FileUtils.copyFileToDirectory(f, toInstanceFolder, false);
                    }

                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }

        final File formXml = new File(formPath);
        final File mediaFolder = FileUtils.getFormMediaDir(formXml);
        String lastSavedPath = FileUtils.getLastSavedPath(mediaFolder);
        // Create stub for last saved
        File tmpLastSaved = new File(lastSavedPath, LAST_SAVED_FILENAME);
        write(tmpLastSaved, STUB_XML.getBytes(Charset.forName("UTF-8")));
    }

    /*
     * Get a time to display for the task, either the planned start time or the actual finish time
     */
    public static String getTaskTime(String status, long actFinish, long taskStart) {

        String s = null;
        long theTime = 0;
        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm");

        if (status != null && (status.equals(Utilities.STATUS_T_COMPLETE) || status.equals(Utilities.STATUS_T_SUBMITTED))) {
            theTime = actFinish;
        } else if (taskStart > 0) {
            theTime = taskStart;
        } else {
            theTime = actFinish;
        }

        df.setTimeZone(TimeZone.getDefault());
        s = df.format(theTime);

        return s;
    }

    /*
     * Convert a time long format to a string
     */
    public static String getTime(long t) {

        SimpleDateFormat df = new SimpleDateFormat("yyyy-MM-dd HH:mm");

        String s = "";
        if (t > 0) {

            df.setTimeZone(TimeZone.getDefault());
            s = df.format(t);
        }

        return s;
    }

    /*
     * Translate a message
     */
    public static String translateMsg(Exception e, String in) {
        String msg = null;
        if (e != null) {
            msg = e.getMessage();
        } else {
            msg = in;
        }
        String out = null;
        if (msg != null) {
            if (msg.contains("Unauthorized") || msg.contains(": 401")) {
                out = Collect.getInstance().getString(R.string.smap_login_unauthorized);
            } else if (msg.contains("Unable to resolve host")) {
                out = msg + ". " + Collect.getInstance().getString(org.odk.collect.strings.R.string.no_connection);
            } else {
                if (e != null) {
                    out = e.getLocalizedMessage();
                } else {
                    out = msg;
                }
            }
        }
        if (out == null) {
            out = Collect.getInstance().getString(R.string.smap_unknown_error) + ": " + in;
        }
        return out;
    }

    public static StringBuilder getUploadMessage(HashMap<String, String> result) {
        StringBuilder message = new StringBuilder();
        message
                .append(Collect.getInstance().getString(R.string.smap_refresh_finished))
                .append(" :: \n\n");

        String[] selectionArgs = null;
        StringBuilder selection = new StringBuilder();
        ArrayList<String> instanceKeys = new ArrayList<String>();

        if (result != null) {   // smap - ignore null results

            for (String key : result.keySet()) {
                try {
                    Integer.parseInt(key);
                    instanceKeys.add(key);
                } catch (Exception e) {
                    message.append(key).append(" - ").append(result.get(key)).append("\n\n");
                }
            }

            selectionArgs = new String[instanceKeys.size()];
            int i = 0;
            for (String key : instanceKeys) {
                if (i > 0) {
                    selection.append(" or ");
                }
                selection.append(InstanceColumns._ID + "=?");
                selectionArgs[i++] = key;
            }
        }

        if (instanceKeys.size() > 0) {
            Cursor results = null;
            try {
                results = new InstancesDao().getInstancesCursor(selection.toString(), selectionArgs);
                if (results != null && results.getCount() > 0) {   // smap add check for results being null
                    results.moveToPosition(-1);
                    while (results.moveToNext()) {
                        String name = results.getString(results
                                .getColumnIndexOrThrow(InstanceColumns.DISPLAY_NAME));
                        String id = results.getString(results
                                .getColumnIndexOrThrow(InstanceColumns._ID));
                        message
                                .append(name)
                                .append(" - ")
                                .append(result.get(id))
                                .append("\n\n");
                    }
                }
            } finally {
                if (results != null) {
                    results.close();
                }
            }
        }


        return message;
    }

    /*
     * True while the app is still on the user name and server it shipped with, so nobody has
     * configured it or logged in yet.
     *
     * Both have to match.  Someone who has pointed the app at their own server, or logged in
     * under a name of their own, has configured it even if the other half is coincidentally
     * still the default.
     */
    private static boolean isUnconfigured(String username, String server) {

        Collect collect = Collect.getInstance();
        if (collect == null) {
            return false;   // Cannot tell, so do not block a registration on it
        }

        String defaultUsername = collect.getString(R.string.default_username);
        String defaultServer = STFileUtils.getSource(collect.getString(R.string.default_server_url));

        return isUnconfigured(username, server, defaultUsername, defaultServer);
    }

    /*
     * Split out from the defaults so it can be tested.  Getting this wrong stops a real device
     * registering, and nothing would report that.
     */
    static boolean isUnconfigured(String username, String server, String defaultUsername, String defaultServer) {

        if (defaultUsername == null || defaultUsername.trim().length() == 0) {
            return false;   // This flavour ships no default user name, so there is nothing to detect
        }

        return defaultUsername.equals(username) && defaultServer != null && defaultServer.equals(server);
    }

    /*
     * How long a successful device registration is trusted before it is asserted again
     */
    private static final long REGISTRATION_REASSERT_MS = 7L * 24 * 60 * 60 * 1000;

    public static void updateServerRegistration(boolean newToken) {

        Timber.i("================================================== Update Server registration");

        // Use fieldTask5 Settings architecture - get Settings from SettingsProvider via DaggerUtils
        org.odk.collect.settings.SettingsProvider settingsProvider =
            org.odk.collect.android.injection.DaggerUtils.getComponent(Collect.getInstance()).settingsProvider();
        org.odk.collect.shared.settings.Settings settings = settingsProvider.getUnprotectedSettings();

        try {

            // Get the token
            String token = settings.getString(ProjectKeys.KEY_SMAP_REGISTRATION_ID);
            if (token != null && token.trim().length() > 0) {

                String username = settings.getString(ProjectKeys.KEY_USERNAME);
                String server = getSource();

                Timber.i("Registration check - username: %s, server: %s, token: %s",
                        username, server, token != null ? "present" : "null");

                if (isUnconfigured(username, server)) {
                    /*
                     * A fresh install carries a default user name and server, and registering
                     * those put every download of the app into the device table under the same
                     * shared name.  Those registrations can never be acted on, as nobody has
                     * logged in yet, and they accumulate for as long as the app is published.
                     */
                    Timber.i("Not registering, the app is still on its shipped defaults");
                } else if (username != null && server != null && token != null && username.trim().length() != 0 && server.trim().length() != 0) {

                    String registeredServer = settings.getString(ProjectKeys.KEY_SMAP_REGISTRATION_SERVER);
                    String registeredUser = settings.getString(ProjectKeys.KEY_SMAP_REGISTRATION_USER);
                    long registeredAt = settings.getLong(ProjectKeys.KEY_SMAP_REGISTRATION_TIME);

                    /*
                     * Re-assert the registration periodically as well as when something changes.
                     *
                     * It heals a device whose registration was recorded before this was fixed and
                     * never actually reached DynamoDB, and one whose row the server deleted after
                     * FCM disabled its endpoint.  Neither has any other way back.
                     */
                    boolean stale = System.currentTimeMillis() - registeredAt > REGISTRATION_REASSERT_MS;

                    // Update the server if the token is new or the server or usernames have changed
                    if (newToken || registeredServer == null || registeredUser == null ||
                            !username.equals(registeredUser) || !server.equals(registeredServer) || stale) {

                        Timber.i("Registering with server - user: %s, server: %s, stale: %s", username, server, stale);

                        final String registeringServer = server;
                        final String registeringUser = username;

                        // smap - Use Dagger to get SmapRegisterForMessagingTask with injected dependencies
                        SmapRegisterForMessagingTask task = new SmapRegisterForMessagingTask(
                            org.odk.collect.android.injection.DaggerUtils.getComponent(Collect.getInstance()).provideDeviceRegistrationService()
                        );
                        /*
                         * Record the registration only once it has reached DynamoDB.  Saving it up
                         * front made a failed registration look successful, and the check above
                         * then blocked every retry for the life of the install.
                         */
                        task.execute(token, registeringServer, registeringUser, () -> {
                            settings.save(ProjectKeys.KEY_SMAP_REGISTRATION_SERVER, registeringServer);
                            settings.save(ProjectKeys.KEY_SMAP_REGISTRATION_USER, registeringUser);
                            settings.save(ProjectKeys.KEY_SMAP_REGISTRATION_TIME, System.currentTimeMillis());
                        });
                    } else {
                        Timber.i("================================================== Notification not required");
                    }
                } else {
                    Timber.w("Registration skipped - missing required values: username=%s, server=%s, token=%s",
                            username != null ? "set" : "null",
                            server != null ? "set" : "null",
                            token != null ? "set" : "null");
                }
            } else {
                Timber.i("No FCM token available for registration");
            }


        } catch (Exception e) {
            Timber.e(e);
        }
    }

    /*
     * Replace single quotes inside a functions parameter with ##
     * The objective is to prevent an error when the xpath of a function is evaluated
     * Currently this is only required for lookup_choices in appearances of type 'eval':
     *   the parameter to be escaped contains pseudo SQL
     *   all occurrences of a single quote within that parameter should be escaped
     */
    public static String escapeSingleQuotesInFn(String in) {
        StringBuilder paramsOut = new StringBuilder("");
        String out = "";
        if (in != null) {

            int idx1 = in.indexOf('(');
            int idx2 = in.lastIndexOf(')');
            if (idx1 >= 0 && idx2 > idx1) {
                String fn = in.substring(0, idx1);
                String params = in.substring(idx1, idx2);
                String end = in.substring(idx2);

                String[] eList = params.split(",");
                for (String s : eList) {
                    s = s.trim();
                    if (s.length() > 2 && s.charAt(0) == '\'' && s.charAt(s.length() - 1) == '\'') {
                        s = s.substring(1, s.length() - 1);
                        s = s.replace("'", "##");
                        s = "'" + s + "'";
                    }

                    if (paramsOut.length() > 0) {
                        paramsOut.append(",");
                    }
                    paramsOut.append(s);
                }
                out = fn + paramsOut.toString() + end;
            }
        }
        return out;
    }

    /*
     * Recursive delete - skipping specified file
     * References https://stackoverflow.com/questions/4943629/how-to-delete-a-whole-folder-and-content
     */
    public static boolean deleteRecursive(File deleteFile, String exceptName) {

        boolean empty = true;
        if (!deleteFile.getName().equals(exceptName)) {
            if (deleteFile.isDirectory())
                for (File child : deleteFile.listFiles()) {
                    if (!child.getName().equals(exceptName)) {
                        empty = empty && deleteRecursive(child, exceptName);
                    } else {
                        empty = false;
                    }
                }
            if (empty) {
                deleteFile.delete();
            }
        } else {
            empty = false;
        }
        return empty;
    }

    private static String getTaskSortOrderExpr(int sortOrder) {
        String sortOrderExpr = InstanceColumns.T_SCHED_START + " ASC, " + InstanceColumns.T_TITLE + " COLLATE NOCASE ASC";

        switch (sortOrder) {
            case ApplicationConstants.SortingOrder.BY_NAME_ASC:
                sortOrderExpr = InstanceColumns.T_TITLE + " COLLATE NOCASE ASC, " + InstanceColumns.T_SCHED_START + " ASC";
                break;
            case ApplicationConstants.SortingOrder.BY_NAME_DESC:
                sortOrderExpr = InstanceColumns.T_TITLE + " COLLATE NOCASE DESC, " + InstanceColumns.T_SCHED_START + " DESC";
                break;
            case ApplicationConstants.SortingOrder.BY_DATE_ASC:
                sortOrderExpr = InstanceColumns.T_SCHED_START + " ASC, " + InstanceColumns.T_TITLE + " ASC";
                break;
            case ApplicationConstants.SortingOrder.BY_DATE_DESC:
                sortOrderExpr = InstanceColumns.T_SCHED_START + " DESC, " + InstanceColumns.T_TITLE + " DESC";
                break;
            case ApplicationConstants.SortingOrder.BY_STATUS_ASC:
                sortOrderExpr = T_TASK_STATUS + " ASC, " + InstanceColumns.T_TITLE + " ASC";
                break;
            case ApplicationConstants.SortingOrder.BY_STATUS_DESC:
                sortOrderExpr = InstanceColumns.T_TASK_STATUS + " DESC, " + InstanceColumns.T_TITLE + " DESC";
                break;
        }
        return sortOrderExpr;
    }

    /*
     * smap
     * Remove control characters, invisible characters and unused code points.
     * this is copied from barcode widget but should be a common function
     */
    public static String stripInvalidCharacters(String data) {
        return data == null ? null : data.replaceAll("\\p{C}", " ");
    }

}
