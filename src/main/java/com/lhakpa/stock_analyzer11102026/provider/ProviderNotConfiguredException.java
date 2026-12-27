package com.lhakpa.stock_analyzer11102026.provider;

/** The provider cannot be called at all because a required setting is empty. */
public class ProviderNotConfiguredException extends ProviderUnavailableException {

    private final String setting;

    public ProviderNotConfiguredException(String setting, String message) {
        super(message);
        this.setting = setting;
    }

    /** Name of the empty setting, never its value. */
    public String setting() {
        return setting;
    }
}
