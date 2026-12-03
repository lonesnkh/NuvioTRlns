package org.nuviotrlns.phone;
import org.nuviotrlns.phone.IProviderFetch;
interface IProviderSandbox {
    String streams(String script, int tmdb, String kind, int season, int episode, String providerId, IProviderFetch fetcher);
}
