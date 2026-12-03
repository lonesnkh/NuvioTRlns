package org.nuviotrlns.phone;
interface IProviderFetch {
    String get(String url);
    String request(String url, String method, String headers, String body, String redirect);
}
