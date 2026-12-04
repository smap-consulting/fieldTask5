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

import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.net.Uri;

import org.odk.collect.android.R;
import org.odk.collect.android.application.Collect;
import au.smap.fieldTask.database.TaskResponseAssignment;
import org.odk.collect.forms.instances.Instance;
import org.odk.collect.android.provider.FormsProviderAPI.FormsColumns;
import org.odk.collect.android.provider.InstanceProviderAPI.InstanceColumns;
import org.odk.collect.android.storage.StoragePathProvider;
import org.odk.collect.android.storage.StorageSubdirectory;
import org.odk.collect.android.utilities.STFileUtils;
import org.odk.collect.android.utilities.FileUtils;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashMap;

import timber.log.Timber;

import static org.odk.collect.androidshared.utils.PathUtils.getAbsoluteFilePath;
import static org.odk.collect.strings.localization.LocalizedApplicationKt.getLocalizedString;

public class ManageForm {

	public class ManageFormDetails {
         public long id = 0;
		 public String formName = null;
	     public String formPath = null;
	     public String submissionUri = null;
	     public String formMediaPath = null;
	     public String version = null;
	     public boolean exists = false;
	}

	public ManageFormDetails getFormDetails(String formId, String formVersionString, String source) {

		ManageFormDetails fd = new ManageFormDetails();
   	 	Cursor c = null;

		try {

			/*
			 * If the version is not set then get any version
			 */
			String selectionClause = null;
			String [] selectionArgs = null;
			if(formVersionString != null) {
				selectionClause = FormsColumns.JR_FORM_ID + "=? AND "
						+ FormsColumns.JR_VERSION + "=? AND "
						+ FormsColumns.SOURCE + "=?";
				selectionArgs = new String[] { formId, formVersionString, source };
			} else {
				selectionClause = FormsColumns.JR_FORM_ID + "=? AND "
						+ FormsColumns.SOURCE + "=?";
				selectionArgs = new String[] { formId, source };
			}

        	String [] proj = {FormsColumns._ID, FormsColumns.DISPLAY_NAME, FormsColumns.JR_FORM_ID,
        			FormsColumns.SUBMISSION_URI,FormsColumns.FORM_FILE_PATH, FormsColumns.FORM_MEDIA_PATH,
					FormsColumns.JR_VERSION};

        	final ContentResolver resolver = Collect.getInstance().getContentResolver();
        	c = resolver.query(FormsColumns.CONTENT_URI, proj, selectionClause, selectionArgs, null);

        	if(c.getCount() > 0) {

            	// Form is already on the phone
	        	 c.moveToFirst();
	        	 fd.id = c.getLong(c.getColumnIndexOrThrow(FormsColumns._ID));
	             fd.formName = c.getString(c.getColumnIndexOrThrow(FormsColumns.DISPLAY_NAME));
	             fd.submissionUri = c.getString(c.getColumnIndexOrThrow(FormsColumns.SUBMISSION_URI));
	             fd.formPath = c.getString(c.getColumnIndexOrThrow(FormsColumns.FORM_FILE_PATH));
                 fd.formMediaPath = getAbsoluteFilePath(new StoragePathProvider().getDirPath(StorageSubdirectory.FORMS), c.getString(c.getColumnIndexOrThrow(FormsColumns.FORM_MEDIA_PATH)));
                 fd.version = c.getString(c.getColumnIndexOrThrow(FormsColumns.JR_VERSION));
	             fd.exists = true;

        	} else {
        		fd.exists = false;
        	}
		 } catch (Throwable e) {
       		 Timber.e("ManageForm: %s", e.getMessage());
    	 } finally {
		    if(c != null) {
                c.close();
            }
        }


		return fd;
	}

    public ManageFormDetails getFormDetailsNoVersion(String formId) {

        ManageFormDetails fd = new ManageFormDetails();
        String source = Utilities.getSource();
        Cursor c = null;

        try {

            // Only forms that have not been deleted, the most recently downloaded first, so that
            // an older version of the form left on the phone is not used
            String selectionClause = FormsColumns.JR_FORM_ID + "=? AND "
                    + FormsColumns.SOURCE + "=? AND "
                    + FormsColumns.DELETED_DATE + " IS NULL";

            String [] selectionArgs = new String[] { formId, source };
            String [] proj = {FormsColumns._ID, FormsColumns.DISPLAY_NAME, FormsColumns.JR_FORM_ID,
                    FormsColumns.SUBMISSION_URI,FormsColumns.FORM_FILE_PATH};
            String sortOrder = FormsColumns.DATE + " DESC, " + FormsColumns._ID + " DESC";

            final ContentResolver resolver = Collect.getInstance().getContentResolver();
            c = resolver.query(FormsColumns.CONTENT_URI, proj, selectionClause, selectionArgs, sortOrder);

            if(c.getCount() > 0) {

                // Form is already on the phone
                c.moveToFirst();
                fd.id = c.getLong(c.getColumnIndexOrThrow(FormsColumns._ID));
                fd.formName = c.getString(c.getColumnIndexOrThrow(FormsColumns.DISPLAY_NAME));
                fd.exists = true;

            } else {
                fd.exists = false;
            }
        } catch (Throwable e) {
            Timber.e("ManageForm: %s", e.getMessage());
        }
        c.close();

        return fd;
    }

    public void updateFormDetails(Long id, String displayName, boolean tasks_only, boolean read_only, boolean searchLocalData) {


        try {

            Uri formUri =  Uri.withAppendedPath(FormsColumns.CONTENT_URI, id.toString());

            ContentValues values = new ContentValues();
            values.put(FormsColumns.DISPLAY_NAME, displayName);
            values.put(FormsColumns.TASKS_ONLY, tasks_only ? "yes" : "no");
			values.put(FormsColumns.READ_ONLY, read_only ? "yes" : "no");
            values.put(FormsColumns.SEARCH_LOCAL_DATA, searchLocalData ? "yes" : "no");

            Collect.getInstance().getContentResolver().update(formUri, values, null, null);


        } catch (Throwable e) {
            Timber.e("ManageForm: %s", e.getMessage());
        }

    }

    /*
     * Delete any forms not in the passed in HashMap.
     * Forms are always hard-deleted. Instances whose form is missing are treated as
     * orphans — excluded from submission and shown with a distinct icon in the task list.
     * When the form is re-downloaded, orphan instances automatically become submittable again.
     */
    public void deleteForms(HashMap <String, String> formMap, HashMap <String, String> results) {


   	 	Cursor c = null;

		try {

        	String [] proj = {FormsColumns._ID, FormsColumns.JR_FORM_ID, FormsColumns.JR_VERSION};

			String selectClause = FormsColumns.SOURCE + "='" + Utilities.getSource() + "' or " +
					FormsColumns.SOURCE + " is null";

        	final ContentResolver resolver = Collect.getInstance().getContentResolver();
        	c = resolver.query(FormsColumns.CONTENT_URI, proj, selectClause, null, null);

        	ArrayList<Long> formsToDelete = new ArrayList<Long> ();
        	if(c.getCount() > 0) {


	        	 while(c.moveToNext()) {
		        	 Long table_id = c.getLong(c.getColumnIndexOrThrow(FormsColumns._ID));
		             String formId = c.getString(c.getColumnIndexOrThrow(FormsColumns.JR_FORM_ID));
		             String version = c.getString(c.getColumnIndexOrThrow(FormsColumns.JR_VERSION));

                     Timber.i("   Delete Check: Found Form Id: " + formId + " : " + version);

		             // Make sure this form has not just been downloaded in which case it will be in the formMap
		             if(formMap.get(formId + "_v_" + version) == null) {
		            	 Timber.i("   Delete: " + formId + "_v_" + version);
                         formsToDelete.add(table_id);
		             } else {
		            	 Timber.i("   Don't Delete: Keep this one");
		             }
	        	 }
	        	 if(formsToDelete.size() > 0) {

	        			Long[] formArray = formsToDelete.toArray(new Long[formsToDelete.size()]);
	        			// delete files from database and then from file system
	        			for (int i = 0; i < formArray.length; i++) {

	        				try {
	        		            Uri deleteForm =
	        		                Uri.withAppendedPath(FormsColumns.CONTENT_URI, formArray[i].toString());

	        		           resolver.delete(deleteForm, null, null);

	        				} catch ( Exception ex ) {
	        					Timber.e("Error deleting forms: during delete of: " + formArray[i].toString() + " exception: "  + ex.toString());
	        					results.put("Error " + formArray[i].toString() + ": ", " during delete of form "  + " : " + ex.toString());
	        				}
	        		    }

	        	 }

        	}
		 } catch (Throwable e) {
       		 Timber.e("ManageForm Error: %s", e.getMessage());
    	 }
		c.close();

    }

    /*
	 * Parameters
	 *   formId:  	Stored as jrFormId in the forms database.
	 *   formURL:	URL to download the form
	 *   			Not stored
	 *   instanceDataURL:
	 *   			URL to download the data.
	 *   			Not stored
	 *
	 */
    public ManageFormResponse insertInstance(TaskResponseAssignment ta, long assignmentId, String source, String serverUrl, int version) {

        int formVersion = ta.task.form_version;
        String initialDataURL = ta.task.initial_data;

        String instancePath = null;
        ManageFormResponse mfResponse = new ManageFormResponse();
    	ManageFormDetails fd = getFormDetails(ta.task.form_id, null, source);    // Get the form details

    	if(!fd.exists) {
            mfResponse.isError = true;
            mfResponse.statusMsg = "Form not found on device: " + ta.task.form_id;
            return mfResponse;
        }

        boolean isCaseOrReference = ta.task.type != null
                && (ta.task.type.equals("case") || ta.task.type.equals("reference"));

        // Get the instance path - a new, timestamped folder
        instancePath = getInstancePath(fd.formPath, assignmentId, ta.task.update_id);

        // Download the instance data to the NEW path first.  Only once it succeeds do we
        // delete any existing case / reference for this record, so a failed download on a
        // slow link never destroys the copy already on the phone.
        if(instancePath != null && initialDataURL != null) {
            File f = new File(instancePath);
            try {
                Utilities smapUtilities = new Utilities();
                smapUtilities.downloadInstanceFile(f, initialDataURL, serverUrl, ta.task.form_id, version);
            } catch (Exception e) {
                e.printStackTrace();
                deleteInstanceFolder(instancePath);     // remove the partial download; leave the existing record intact
                mfResponse.isError = true;
                mfResponse.statusMsg = getLocalizedString(Collect.getInstance(), R.string.smap_media_download, initialDataURL, instancePath)
                        + " " + e.getMessage();
                return mfResponse;
            }
        }

        // Download succeeded (or none required) - replace any existing case / reference for
        // this record.  deleteOldCase matches on update_id so it removes just the old version.
        if(isCaseOrReference) {
            Utilities.deleteOldCase(ta.task.update_id);
        }

        if(ta.task.title == null) {
            ta.task.title = "local: " + STFileUtils.getName(fd.formPath);
        }

        // Write the new instance entry into the instance content provider
        try {
            mfResponse.mUri = writeInstanceDatabase(ta.task.form_id, fd.version, fd.formName, fd.submissionUri,
                    instancePath, ta, fd.formPath);
        } catch (Throwable e) {
            e.printStackTrace();
            mfResponse.isError = true;
            mfResponse.statusMsg = "Unable to insert instance " + ta.task.form_id + " into instance database.";
            return mfResponse;
        }

        mfResponse.isError = false;
        mfResponse.formPath = fd.formPath;
        mfResponse.instancePath = instancePath;
        return mfResponse;
    }

    /*
     * Best-effort removal of a partially-downloaded instance folder so a failed download
     * does not leave orphan files behind. The folder is newly created for this download and
     * not yet referenced by the instances database.
     */
    private void deleteInstanceFolder(String instancePath) {
        try {
            File dir = new File(instancePath).getParentFile();
            if (dir != null && dir.exists()) {
                File[] files = dir.listFiles();
                if (files != null) {
                    for (File child : files) {
                        child.delete();
                    }
                }
                dir.delete();
            }
        } catch (Exception e) {
            Timber.e("Failed to clean up partial instance download: %s", e.getMessage());
        }
    }

    private Uri writeInstanceDatabase(String jrformid, String jrVersion, String formName,
                                      String submissionUri, String instancePath, TaskResponseAssignment ta, String formPath) throws Throwable {

    	ContentValues values = new ContentValues();

    	values.put(InstanceColumns.JR_FORM_ID, jrformid);
    	values.put(InstanceColumns.SOURCE, Utilities.getSource());
    	values.put(InstanceColumns.JR_VERSION, jrVersion);
    	values.put(InstanceColumns.SUBMISSION_URI, submissionUri);
    	values.put(InstanceColumns.INSTANCE_FILE_PATH, new StoragePathProvider().getInstanceDbPath(instancePath));
    	values.put(InstanceColumns.DISPLAY_NAME, formName);
    	values.put(InstanceColumns.STATUS, Instance.STATUS_INCOMPLETE);

    	// Add task geofence values
        values.put(InstanceColumns.T_SHOW_DIST, ta.task.show_dist);
        values.put(InstanceColumns.T_HIDE, (ta.task.show_dist > 0) ? 1 : 0);

        values.put(InstanceColumns.ACT_LON, 0.0);
        values.put(InstanceColumns.ACT_LAT, 0.0);
        values.put(InstanceColumns.T_TITLE, ta.task.title);
        values.put(InstanceColumns.T_ASS_ID, ta.assignment.assignment_id);
        values.put(InstanceColumns.T_TASK_SRV_ID, ta.task.id);
        String taskStatus = ta.assignment.assignment_status;
        if (ta.task.repeat && Utilities.STATUS_T_SUBMITTED.equals(taskStatus)) {
            taskStatus = Utilities.STATUS_T_ACCEPTED;     // smap - a repeating task can be done again
        }
        values.put(InstanceColumns.T_TASK_STATUS, taskStatus);
		values.put(InstanceColumns.T_REPEAT, ta.task.repeat ? 1 : 0);
		values.put(InstanceColumns.T_UPDATEID, ta.task.update_id);
		values.put(InstanceColumns.T_LOCATION_TRIGGER, ta.task.location_trigger);
        if(ta.task.scheduled_at != null) {
            values.put(InstanceColumns.T_SCHED_START, ta.task.scheduled_at.getTime());
        }
        if(ta.task.scheduled_finish != null) {
            values.put(InstanceColumns.T_SCHED_FINISH, ta.task.scheduled_finish.getTime());
        }
        values.put(InstanceColumns.FORM_PATH, formPath);
        values.put(InstanceColumns.T_ADDRESS, ta.task.address);
        values.put(InstanceColumns.T_IS_SYNC, Utilities.STATUS_SYNC_YES);
        values.put(InstanceColumns.T_TASK_TYPE, ta.task.type);
        values.put(InstanceColumns.T_ASSIGNEE, ta.task.assignee);
        values.put(InstanceColumns.T_UPLOAD_TIME, ta.task.update_time);     // smap - server record timestamp for change detection

        // Add target location
        if (ta.location != null && ta.location.geometry != null && ta.location.geometry.coordinates != null && ta.location.geometry.coordinates.length >= 1) {
            // Set the location of the task to the first coordinate pair
            String firstCoord = ta.location.geometry.coordinates[0];
            String [] fc = firstCoord.split(" ");
            if(fc.length > 1) {
                values.put(InstanceColumns.SCHED_LON, fc[0]);
                values.put(InstanceColumns.SCHED_LAT, fc[1]);
            }
            StringBuilder builder = new StringBuilder();
            for(String coord : ta.location.geometry.coordinates) {
                builder.append(coord);
                builder.append(",");
            }
            values.put(InstanceColumns.GEOMETRY, builder.toString());
            values.put(InstanceColumns.GEOMETRY_TYPE, ta.location.geometry.type);
        }


        values.put(InstanceColumns.CAN_EDIT_WHEN_COMPLETE, Boolean.toString(true));
        values.put(InstanceColumns.CAN_DELETE_BEFORE_SEND, Boolean.toString(true));

    	return Collect.getInstance().getContentResolver()
    			.insert(InstanceColumns.CONTENT_URI, values);
    }

    /*
     * Instance path is based on basepath, filename, timestamp and the task id
     * Paramters
     *  formPath:   Used to obtain the filename
     *  assignment_id:	    Used to guarantee uniqueness when multiple tasks for the same form are assigned
     */
    public String getInstancePath(String formPath, long assignmentId, String updateId) {
        String instancePath = null;
        updateId = (updateId == null) ? "" : "_" + updateId;

        if(formPath != null) {
	    	String time = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss")
	                        .format(Calendar.getInstance().getTime());
            String formFileName =
                formPath.substring(formPath.lastIndexOf('/') + 1, formPath.lastIndexOf('.'));
            String path = new StoragePathProvider().getDirPath(StorageSubdirectory.INSTANCES) + "/" + formFileName + time + "_" + assignmentId + updateId;
            if (FileUtils.createFolder(path)) {
                instancePath = path + "/instance.xml";
            }
        }

        return instancePath;
    }

}
