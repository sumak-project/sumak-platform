<#import "template.ftl" as layout>
<#-- SCRUM-261: shown by the sumak-single-session authenticator when the same administrator already has a session for this client. -->
<@layout.registrationLayout displayMessage=false; section>
    <#if section = "header">
        ${msg("sessionConfirmTitle")}
    <#elseif section = "form">
        <form id="kc-session-confirm-form" action="${url.loginAction}" method="post">
            <p id="kc-session-confirm-text">${msg("sessionConfirmText")}</p>
            <p id="kc-session-confirm-warning"><strong>${msg("sessionConfirmWarning")}</strong></p>
            <div id="kc-form-buttons" class="${properties.kcFormGroupClass!}">
                <input class="${properties.kcButtonClass!} ${properties.kcButtonPrimaryClass!} ${properties.kcButtonBlockClass!} ${properties.kcButtonLargeClass!}"
                       name="continue" id="kc-session-continue" type="submit" value="${msg("sessionConfirmContinue")}"/>
            </div>
            <div class="${properties.kcFormGroupClass!}">
                <input class="${properties.kcButtonClass!} ${properties.kcButtonSecondaryClass!} ${properties.kcButtonBlockClass!} ${properties.kcButtonLargeClass!}"
                       name="cancel" id="kc-session-cancel" type="submit" value="${msg("sessionConfirmCancel")}"/>
            </div>
        </form>
    </#if>
</@layout.registrationLayout>
