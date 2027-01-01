package com.daquv.quviweb.apps;

/** Where the shell learns the deployment's branding. Never null, and never slow twice: a page waits on it. */
public interface BrandingSource {

    Branding current();
}
