(function () {
    'use strict';

    var root = document.getElementById('submission-detail');
    if (!root) {
        return;
    }

    var id = root.getAttribute('data-id');
    var status = root.getAttribute('data-status');
    if (status === 'FINISHED') {
        return;
    }

    var STATUS_TEXT = {PENDING: '排队中', JUDGING: '判题中', FINISHED: '已完成'};
    var MAX_POLLS = 600;
    var MAX_FAILURES = 5;
    var polls = 0;
    var failures = 0;
    var timer = null;

    function setText(id, text) {
        var el = document.getElementById(id);
        if (el) {
            el.textContent = text;
        }
    }

    function renderCases(cases) {
        var tbody = document.getElementById('cases-body');
        if (!tbody || !cases) {
            return;
        }
        tbody.innerHTML = '';
        cases.forEach(function (c) {
            var tr = document.createElement('tr');
            [c.caseNo, c.status, c.timeMs, c.memoryKb, c.outputPreview == null ? '' : c.outputPreview]
                .forEach(function (value) {
                    var td = document.createElement('td');
                    td.textContent = value;
                    tr.appendChild(td);
                });
            tbody.appendChild(tr);
        });
    }

    function showHint(message) {
        var hint = document.getElementById('poll-hint');
        if (hint) {
            hint.textContent = message;
            hint.style.display = 'block';
        }
    }

    function stop(message) {
        if (timer !== null) {
            window.clearTimeout(timer);
            timer = null;
        }
        if (message) {
            showHint(message);
        }
    }

    function schedule(delay) {
        timer = window.setTimeout(poll, delay);
    }

    function poll() {
        timer = null;
        if (polls >= MAX_POLLS) {
            stop('判题耗时较长，请稍后刷新页面查看结果');
            return;
        }
        polls += 1;
        fetch('/api/submissions/' + id)
            .then(function (response) {
                if (response.status === 401) {
                    stop();
                    window.location.href = '/login?expired';
                    return null;
                }
                if (!response.ok) {
                    throw new Error('HTTP ' + response.status);
                }
                return response.json();
            })
            .then(function (data) {
                if (!data) {
                    return;
                }
                failures = 0;
                status = data.status;
                setText('status-text', STATUS_TEXT[status] || status);
                setText('result-text', data.result == null ? '-' : data.result);
                setText('passed-text', data.passedCases + ' / ' + data.totalCases);
                setText('time-text', data.timeUsedMs + ' ms');
                setText('memory-text', data.memoryUsedKb + ' KB');
                renderCases(data.cases);
                if (status === 'FINISHED') {
                    stop();
                    window.location.reload();
                    return;
                }
                schedule(1000);
            })
            .catch(function () {
                failures += 1;
                if (failures >= MAX_FAILURES) {
                    stop('无法获取判题状态，请稍后刷新页面重试');
                    return;
                }
                schedule(Math.min(5000, 1000 * failures));
            });
    }

    schedule(1000);
})();
