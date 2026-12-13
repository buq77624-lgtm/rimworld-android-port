package com.local.waylith.port;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.Locale;

/**
 * Hands the system's package installer an installation package that the launcher found in one of its own folders:
 * the installer cannot read a file path, and the game's own FilesProvider is for the documents UI only
 * (MANAGE_DOCUMENTS). Only what lies in the launcher's cache (launcher-scan) is served, by name.
 */
public final class ApkProvider extends ContentProvider
{
    static Uri uriFor(Context context, File apk)
    {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".apk").appendPath(apk.getName()).build();
    }

    private File fileOf(Uri uri) throws FileNotFoundException
    {
        Context ctx = getContext();
        if (ctx == null || uri == null)
        {
            throw new FileNotFoundException(String.valueOf(uri));
        }
        String name = uri.getLastPathSegment();
        if (name == null || name.isEmpty() || name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
            || name.contains("..") || !name.toLowerCase(Locale.US).endsWith(".apk"))
        {
            throw new FileNotFoundException(String.valueOf(uri));
        }
        File file = new File(new File(ctx.getCacheDir(), "launcher-scan"), name);
        if (!file.isFile())
        {
            throw new FileNotFoundException(name);
        }
        return file;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException
    {
        return ParcelFileDescriptor.open(fileOf(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri)
    {
        return "application/vnd.android.package-archive";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder)
    {
        File file;
        try
        {
            file = fileOf(uri);
        }
        catch (FileNotFoundException e)
        {
            return null;
        }
        String[] cols = (projection == null || projection.length == 0)
            ? new String[] { OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE }
            : projection;
        MatrixCursor cursor = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++)
        {
            String col = cols[i];
            if (OpenableColumns.DISPLAY_NAME.equals(col))
            {
                row[i] = file.getName();
            }
            else if (OpenableColumns.SIZE.equals(col))
            {
                row[i] = Long.valueOf(file.length());
            }
            else if ("mime_type".equals(col))
            {
                row[i] = "application/vnd.android.package-archive";
            }
            else
            {
                row[i] = null;
            }
        }
        cursor.addRow(row);
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values)
    {
        return null;
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs)
    {
        return 0;
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs)
    {
        return 0;
    }

    @Override public boolean onCreate()
    {
        return true;
    }
}
