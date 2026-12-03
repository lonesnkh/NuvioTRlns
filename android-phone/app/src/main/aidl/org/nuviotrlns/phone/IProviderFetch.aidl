package org.nuviotrlns.phone;
import android.os.ParcelFileDescriptor;
interface IProviderFetch {
    ParcelFileDescriptor request(String url, String method, String headers, String body, String redirect);
}
