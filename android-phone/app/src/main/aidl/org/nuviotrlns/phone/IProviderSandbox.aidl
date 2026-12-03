package org.nuviotrlns.phone;
import org.nuviotrlns.phone.IProviderFetch;
import android.os.ParcelFileDescriptor;
interface IProviderSandbox {
    ParcelFileDescriptor streams(in ParcelFileDescriptor script, int tmdb, String kind, int season, int episode, String providerId, IProviderFetch fetcher);
}
