<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=true; section>
    <#if section = "header">
        ${msg("eimzoTitle")}
    <#elseif section = "form">
        <#if eimzoUnverified>
            <div class="${properties.kcFormGroupClass!} alert alert-warning" id="eimzo-unverified">
                ${msg("eimzoUnverifiedWarning")}
            </div>
        </#if>
        <form id="kc-eimzo-form" class="${properties.kcFormClass!}" action="${url.loginAction}" method="post"
              data-challenge="${eimzoChallenge}" data-apikeys="${eimzoApiKeys}">
            <input type="hidden" id="eimzo-pkcs7" name="pkcs7" />
            <input type="hidden" id="eimzo-subject" name="subject" />
            <div class="${properties.kcFormGroupClass!}">
                <label for="eimzo-key" class="${properties.kcLabelClass!}">${msg("eimzoSelectLabel")}</label>
                <select id="eimzo-key" class="${properties.kcInputClass!}"></select>
                <p id="eimzo-hint"
                   data-connecting="${msg('eimzoConnecting')}"
                   data-noapp="${msg('eimzoNoApp')}"
                   data-nokeys="${msg('eimzoNoKeys')}"
                   data-apikey="${msg('eimzoApiKeyRejected')}">${msg("eimzoHint")}</p>
            </div>
            <div class="${properties.kcFormGroupClass!}">
                <button id="eimzo-submit" type="button" disabled
                        class="${properties.kcButtonClass!} ${properties.kcButtonPrimaryClass!} ${properties.kcButtonBlockClass!} ${properties.kcButtonLargeClass!}">
                    ${msg("eimzoSubmit")}
                </button>
            </div>
        </form>
        <#noparse>
        <script>
            (function () {
                var form = document.getElementById('kc-eimzo-form');
                var select = document.getElementById('eimzo-key');
                var button = document.getElementById('eimzo-submit');
                var hint = document.getElementById('eimzo-hint');
                var keys = [];
                var ready = hint.textContent;

                // E-IMZO speaks a one-shot JSON protocol over a local WebSocket: connect,
                // send one message, read one reply, close. Their own SDK is a wrapper over
                // exactly this, so we talk to it directly rather than vendoring their file.
                var URL = (location.protocol.toLowerCase() === 'https:'
                    ? 'wss://127.0.0.1:64443' : 'ws://127.0.0.1:64646') + '/service/cryptapi';

                function call(message) {
                    return new Promise(function (resolve, reject) {
                        var socket;
                        try {
                            socket = new WebSocket(URL);
                        } catch (e) {
                            reject(e);
                            return;
                        }
                        socket.onmessage = function (event) {
                            socket.close();
                            try {
                                resolve(JSON.parse(event.data));
                            } catch (e) {
                                reject(e);
                            }
                        };
                        socket.onerror = function () { reject(new Error('websocket')); };
                        socket.onclose = function (e) { if (e.code !== 1000) { reject(new Error('closed ' + e.code)); } };
                        socket.onopen = function () { socket.send(JSON.stringify(message)); };
                    });
                }

                function fail(which) {
                    hint.textContent = hint.getAttribute('data-' + which);
                    select.style.display = 'none';
                    button.disabled = true;
                }

                // The alias is a flat X.500 string; CN is what a person recognises,
                // and the PINFL under 1.2.860.3.16.1.2 is what the server matches on.
                function label(alias) {
                    var cn = /(^|,)\s*CN\s*=\s*([^,]*)/i.exec(alias);
                    var pinfl = /(^|,)\s*1\.2\.860\.3\.16\.1\.2\s*=\s*([0-9]{14})/.exec(alias);
                    return (cn ? cn[2].trim() : alias) + (pinfl ? ' — ' + pinfl[2] : '');
                }

                hint.textContent = hint.getAttribute('data-connecting');

                call({ name: 'apikey', arguments: form.dataset.apikeys.split(',') })
                    .then(function (data) {
                        if (!data.success) { throw new Error('apikey'); }
                        // ponytail: PFX keys only. ID-cards and USB tokens live behind the
                        // idcard/ftjc/ckc plugins -- add them when someone actually has one.
                        return call({ plugin: 'pfx', name: 'list_all_certificates' });
                    })
                    .then(function (data) {
                        if (!data.success) { throw new Error('list'); }
                        keys = data.certificates || [];
                        if (!keys.length) { fail('nokeys'); return; }
                        keys.forEach(function (key, index) {
                            var option = document.createElement('option');
                            option.value = String(index);
                            option.textContent = label(key.alias);
                            select.appendChild(option);
                        });
                        hint.textContent = ready;
                        button.disabled = false;
                    })
                    .catch(function (e) {
                        fail(e && e.message === 'apikey' ? 'apikey' : 'noapp');
                    });

                button.addEventListener('click', function () {
                    var key = keys[Number(select.value)];
                    if (!key) { return; }
                    button.disabled = true;

                    call({ plugin: 'pfx', name: 'load_key', arguments: [key.disk, key.path, key.name, key.alias] })
                        .then(function (data) {
                            if (!data.success) { throw new Error(data.reason || 'load_key'); }
                            // Attached ('no'), so the signed challenge travels inside the
                            // document and E-IMZO-SERVER can compare it with its own copy.
                            return call({
                                plugin: 'pkcs7',
                                name: 'create_pkcs7',
                                arguments: [btoa(form.dataset.challenge), data.keyId, 'no']
                            });
                        })
                        .then(function (data) {
                            if (!data.success) { throw new Error(data.reason || 'create_pkcs7'); }
                            document.getElementById('eimzo-pkcs7').value = data.pkcs7_64;
                            document.getElementById('eimzo-subject').value = key.alias;
                            form.submit();
                        })
                        .catch(function (e) {
                            hint.textContent = (e && e.message) ? e.message : hint.getAttribute('data-noapp');
                            button.disabled = false;
                        });
                });
            })();
        </script>
        </#noparse>
    </#if>
</@layout.registrationLayout>
