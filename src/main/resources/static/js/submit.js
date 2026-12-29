(function () {
    'use strict';

    var form = document.getElementById('submit-form');
    if (!form) {
        return;
    }

    var csrfMeta = document.querySelector('meta[name="_csrf"]');
    var csrfHeaderMeta = document.querySelector('meta[name="_csrf_header"]');
    var errorBox = form.querySelector('.error');

    function showError(message) {
        if (!errorBox) {
            return;
        }
        errorBox.textContent = message;
        errorBox.style.display = 'block';
    }

    function readErrorMessage(response) {
        return response.text().then(function (text) {
            if (!text) {
                return '提交失败（HTTP ' + response.status + '）';
            }
            try {
                var data = JSON.parse(text);
                if (data && (data.message || data.error)) {
                    return data.message || data.error;
                }
            } catch (ignored) {
                // Not JSON; fall through to text.
            }
            return text.length > 500 ? text.substring(0, 500) : text;
        });
    }

    form.addEventListener('submit', function (event) {
        event.preventDefault();
        if (errorBox) {
            errorBox.style.display = 'none';
            errorBox.textContent = '';
        }

        var problemId = Number(form.getAttribute('data-problem-id'));
        var language = form.querySelector('select[name="language"]').value;
        var sourceCode = form.querySelector('textarea[name="sourceCode"]').value;

        var headers = {'Content-Type': 'application/json'};
        if (csrfMeta && csrfHeaderMeta) {
            headers[csrfHeaderMeta.content] = csrfMeta.content;
        }

        fetch('/api/submissions', {
            method: 'POST',
            headers: headers,
            body: JSON.stringify({problemId: problemId, language: language, sourceCode: sourceCode})
        }).then(function (response) {
            if (response.status === 401) {
                showError('登录已过期，请重新登录');
                window.setTimeout(function () {
                    window.location.href = '/login?expired';
                }, 800);
                return;
            }
            if (response.ok) {
                return response.json().then(function (data) {
                    window.location.href = '/submissions/' + data.id;
                });
            }
            return readErrorMessage(response).then(function (message) {
                showError(message);
            });
        }).catch(function () {
            showError('网络错误，请稍后重试');
        });
    });
})();
