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

    var timer = setInterval(function () {
        fetch('/api/submissions/' + id)
            .then(function (response) {
                if (!response.ok) {
                    return null;
                }
                return response.json();
            })
            .then(function (data) {
                if (!data) {
                    return;
                }
                status = data.status;
                setText('status-text', STATUS_TEXT[status] || status);
                setText('result-text', data.result == null ? '-' : data.result);
                setText('passed-text', data.passedCases + ' / ' + data.totalCases);
                setText('time-text', data.timeUsedMs + ' ms');
                setText('memory-text', data.memoryUsedKb + ' KB');
                renderCases(data.cases);
                if (status === 'FINISHED') {
                    clearInterval(timer);
                    window.location.reload();
                }
            })
            .catch(function () {
                // Keep polling on transient network errors.
            });
    }, 1000);
})();
