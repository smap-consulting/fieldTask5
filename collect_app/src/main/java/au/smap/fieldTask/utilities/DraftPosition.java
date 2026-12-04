package au.smap.fieldTask.utilities;

import org.javarosa.core.model.FormIndex;
import org.javarosa.form.api.FormEntryController;
import org.odk.collect.android.javarosawrapper.FormController;
import org.odk.collect.android.storage.StoragePathProvider;
import org.odk.collect.android.storage.StorageSubdirectory;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

import timber.log.Timber;

/*
 * smap - The question a user was on when they saved a draft, so that the draft reopens there
 *
 * Kept apart from ODK's form index file, which is only used for forms that cannot move backwards,
 * is written on every swipe and is removed when the user leaves without saving.  This position
 * is written when the draft is saved and so always matches the saved data.
 */
public final class DraftPosition {

    private DraftPosition() {
    }

    private static File file(File instanceFile) {
        File cacheDir = new File(new StoragePathProvider().getOdkDirPath(StorageSubdirectory.CACHE));
        return new File(cacheDir, instanceFile.getName() + ".position");
    }

    /*
     * The current question, to record once the draft has been saved; taken before saving as
     * checking the answers can move the form's position
     * Null at the start or end of the form, the draft then opens at the start as before
     */
    public static String current(FormController formController) {
        try {
            int event = formController.getEvent();
            if (event == FormEntryController.EVENT_BEGINNING_OF_FORM || event == FormEntryController.EVENT_END_OF_FORM) {
                return null;
            }
            String xpath = formController.getXPath(formController.getFormIndex());
            return xpath == null || xpath.equals("unexpected") ? null : xpath;
        } catch (Exception e) {
            Timber.e(e, "Could not get the draft position");
            return null;
        }
    }

    public static void save(File instanceFile, String xpath) {
        if (instanceFile == null) {
            return;
        }
        if (xpath == null) {
            remove(instanceFile);
            return;
        }
        try {
            Files.write(file(instanceFile).toPath(), xpath.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Timber.e(e, "Could not save the draft position");
        }
    }

    /*
     * The question to reopen a draft at, or null to start at the beginning
     * Null as well when the question is no longer in the form or is not relevant
     */
    public static FormIndex load(FormController formController) {
        File instanceFile = formController.getInstanceFile();
        if (instanceFile == null) {
            return null;
        }
        File f = file(instanceFile);
        if (!f.exists()) {
            return null;
        }
        try {
            String xpath = new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8).trim();
            return xpath.isEmpty() ? null : formController.getIndexFromXPath(xpath);
        } catch (Exception e) {
            Timber.e(e, "Could not read the draft position");
            return null;
        }
    }

    public static void remove(File instanceFile) {
        if (instanceFile != null) {
            File f = file(instanceFile);
            if (f.exists() && !f.delete()) {
                Timber.w("Could not remove the draft position %s", f.getAbsolutePath());
            }
        }
    }
}
