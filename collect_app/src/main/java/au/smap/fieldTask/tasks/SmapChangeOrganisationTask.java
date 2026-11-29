package au.smap.fieldTask.tasks;

import android.os.AsyncTask;
import android.widget.Toast;

import org.odk.collect.android.R;
import org.odk.collect.android.application.Collect;
import org.odk.collect.android.utilities.WebCredentialsUtils;
import org.odk.collect.openrosa.http.OpenRosaHttpInterface;

import java.net.URI;
import java.net.URL;
import java.util.HashMap;

import javax.inject.Inject;

import timber.log.Timber;

/**
 * Background task for changing the current organisation.
 *
 * Works with password and token login: with a token the request goes to /token/api/v1/users/organisation
 * (the http layer adds /token and the x-api-key header).  Afterwards the device is refreshed so the
 * new organisation's forms and tasks replace the old ones; if the change failed the refresh puts the
 * server's current organisation back into the settings.
 */
public class SmapChangeOrganisationTask extends AsyncTask<String, Void, String> {

    private static final long REFRESH_WAIT_MS = 120_000;    // longest wait for a refresh already running

    @Inject
    OpenRosaHttpInterface httpInterface;

    @Inject
    WebCredentialsUtils webCredentialsUtils;

    private String orgName;

    public SmapChangeOrganisationTask() {
        Collect.getInstance().getComponent().inject(this);
    }

    /*
     * Returns null on success, otherwise the reason the change failed
     */
    @Override
    protected String doInBackground(String... params) {

        String server = params[0];
        orgName = params[1];
        String error = null;

        try {
            URI uri = new URL(server + "/api/v1/users/organisation/"
                    + android.net.Uri.encode(orgName, "UTF-8")).toURI();
            // One request: getRequest throws unless the server answers 200, and closes the response
            httpInterface.getRequest(uri, "application/json", webCredentialsUtils.getCredentials(uri),
                    new HashMap<String, String>());
        } catch (Exception e) {
            Timber.e(e, "Change organisation to %s", orgName);
            error = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }

        refresh();
        return error;
    }

    @Override
    protected void onPostExecute(String error) {
        Collect app = Collect.getInstance();
        String msg = (error == null)
                ? app.getString(R.string.smap_org_changed, orgName)
                : app.getString(R.string.smap_org_change_failed, error);
        Toast.makeText(app, msg, Toast.LENGTH_LONG).show();
    }

    /*
     * A refresh that is already running would make DownloadTasksTask return at once, leaving the old
     * organisation's forms on the device, so wait for it to finish first
     */
    private void refresh() {
        long end = System.currentTimeMillis() + REFRESH_WAIT_MS;
        while (Collect.getInstance().isDownloading() && System.currentTimeMillis() < end) {
            try {
                Thread.sleep(500);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
        new DownloadTasksTask().doInBackground();     // also tells the main screen to reload
    }
}
