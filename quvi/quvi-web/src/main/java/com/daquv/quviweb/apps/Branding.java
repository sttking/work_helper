package com.daquv.quviweb.apps;

/**
 * The product's name and look in this deployment. A null field is the product's own first value; the image names are the
 * agent's, under {@link #IMAGES}.
 */
public record Branding(String productName, String primaryColor, String onPrimaryColor, String logoLight, String logoDark,
                       String mark, String favicon) {

    public static final Branding NONE = new Branding(null, null, null, null, null, null, null);
    public static final String IMAGES = "/api/branding/images/";
}
