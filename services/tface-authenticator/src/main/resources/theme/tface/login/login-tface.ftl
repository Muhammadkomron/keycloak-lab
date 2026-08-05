<#import "template.ftl" as layout>
<@layout.registrationLayout displayMessage=true; section>
    <#if section = "header">
        ${msg("tfaceTitle")}
    <#elseif section = "form">
        <form id="kc-tface-form" class="${properties.kcFormClass!}" action="${url.loginAction}" method="post">
            <input type="hidden" id="tface-photo" name="photo" />
            <div id="tface-capture-area" class="${properties.kcFormGroupClass!}">
                <video id="tface-video" autoplay playsinline muted></video>
                <canvas id="tface-canvas"></canvas>
                <p id="tface-hint" data-fallback="${msg('tfaceFallback')}">${msg("tfaceHint")}</p>
                <input id="tface-file" type="file" accept="image/*" capture="user" style="display: none" />
            </div>
            <div class="${properties.kcFormGroupClass!}">
                <button id="tface-capture" type="button"
                        class="${properties.kcButtonClass!} ${properties.kcButtonPrimaryClass!} ${properties.kcButtonBlockClass!} ${properties.kcButtonLargeClass!}">
                    ${msg("tfaceCapture")}
                </button>
            </div>
        </form>
        <#noparse>
        <script>
            (function () {
                var form = document.getElementById('kc-tface-form');
                var video = document.getElementById('tface-video');
                var canvas = document.getElementById('tface-canvas');
                var file = document.getElementById('tface-file');
                var button = document.getElementById('tface-capture');
                var hint = document.getElementById('tface-hint');
                var stream = null;

                // 720px at quality 0.85 is a measured compromise, not a guess. Recognition
                // survives heavy compression, but TFace's anti-spoofing does not: the same
                // face scored deepfake 0.71 at 640/0.80 and 0.99 at 720/0.85. Going further
                // (800px) pushes the form field past Keycloak's ~128KB limit and it 413s.
                function submitFrame(source, width, height) {
                    if (!width || !height) {
                        return;
                    }
                    var scale = Math.min(1, 720 / width);
                    canvas.width = Math.round(width * scale);
                    canvas.height = Math.round(height * scale);
                    canvas.getContext('2d').drawImage(source, 0, 0, canvas.width, canvas.height);
                    document.getElementById('tface-photo').value = canvas.toDataURL('image/jpeg', 0.85);
                    if (stream) {
                        stream.getTracks().forEach(function (track) { track.stop(); });
                    }
                    button.disabled = true;
                    form.submit();
                }

                // No camera (or no https, which getUserMedia requires outside localhost):
                // fall back to the file input, which on phones opens the camera anyway.
                function useFileFallback() {
                    video.style.display = 'none';
                    button.style.display = 'none';
                    hint.textContent = hint.getAttribute('data-fallback');
                    file.style.display = 'inline-block';
                }

                file.addEventListener('change', function () {
                    if (!file.files.length) {
                        return;
                    }
                    var image = new Image();
                    image.onload = function () { submitFrame(image, image.width, image.height); };
                    image.src = URL.createObjectURL(file.files[0]);
                });

                button.addEventListener('click', function () {
                    submitFrame(video, video.videoWidth, video.videoHeight);
                });

                if (navigator.mediaDevices && navigator.mediaDevices.getUserMedia) {
                    navigator.mediaDevices.getUserMedia({ video: { facingMode: 'user', width: 640 } })
                        .then(function (mediaStream) {
                            stream = mediaStream;
                            video.srcObject = mediaStream;
                        })
                        .catch(useFileFallback);
                } else {
                    useFileFallback();
                }
            })();
        </script>
        </#noparse>
    </#if>
</@layout.registrationLayout>
