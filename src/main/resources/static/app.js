let currentSessionId = null;
const USER_ID = 'demo-user';

// Tab 切换
document.querySelectorAll('.nav-item').forEach(btn => {
    btn.addEventListener('click', () => {
        document.querySelectorAll('.nav-item').forEach(b => b.classList.remove('active'));
        document.querySelectorAll('.tab-panel').forEach(p => p.classList.remove('active'));
        btn.classList.add('active');
        const tab = btn.dataset.tab;
        document.getElementById(`tab-${tab}`).classList.add('active');
        if (tab === 'knowledge') loadDocuments();
        if (tab === 'tickets') loadTickets();
        if (tab === 'metrics') loadMetrics();
    });
});

// 快捷提示词
document.querySelectorAll('.pill').forEach(pill => {
    pill.addEventListener('click', () => {
        document.getElementById('chatInput').value = pill.dataset.prompt;
        document.getElementById('chatForm').dispatchEvent(new Event('submit'));
    });
});

document.getElementById('btnNewChat').addEventListener('click', () => {
    currentSessionId = null;
    document.getElementById('chatMessages').innerHTML = '';
    appendSimpleMessage('assistant', '已开启新对话，可以直接提问或调用工单工具。');
    loadSessions();
});

// 回车发送
document.getElementById('chatInput').addEventListener('keydown', e => {
    if (e.key === 'Enter' && !e.shiftKey) {
        e.preventDefault();
        document.getElementById('chatForm').dispatchEvent(new Event('submit'));
    }
});

// SSE 流式发送消息
document.getElementById('chatForm').addEventListener('submit', async e => {
    e.preventDefault();
    const input = document.getElementById('chatInput');
    const message = input.value.trim();
    if (!message) return;

    const btnSend = document.getElementById('btnSend');
    btnSend.disabled = true;
    input.value = '';

    appendSimpleMessage('user', message);
    const assistantNode = createAssistantMessageShell();

    try {
        const resp = await fetch('/api/chat/stream', {
            method: 'POST',
            headers: { 'Content-Type': 'application/json' },
            body: JSON.stringify({
                sessionId: currentSessionId,
                userId: USER_ID,
                message,
                mode: document.getElementById('chatMode').value,
                routePreference: document.getElementById('routePref').value
            })
        });

        const reader = resp.body.getReader();
        const decoder = new TextDecoder('utf-8');
        let buffer = '';

        while (true) {
            const { value, done } = await reader.read();
            if (done) break;
            buffer += decoder.decode(value, { stream: true });
            const chunks = buffer.split('\n\n');
            buffer = chunks.pop() || '';

            for (const rawEvent of chunks) {
                const dataLine = rawEvent.split('\n').find(l => l.startsWith('data:'));
                if (!dataLine) continue;
                const payload = JSON.parse(dataLine.slice(5).trim());
                handleStreamEvent(payload, assistantNode);
            }
        }
        loadSessions();
    } catch (err) {
        assistantNode.bubble.textContent = '请求异常: ' + err.message;
    } finally {
        btnSend.disabled = false;
    }
});

function handleStreamEvent(ev, node) {
    if (ev.sessionId) currentSessionId = ev.sessionId;
    if (ev.type === 'token') {
        if (node.bubble.dataset.placeholder === '1') {
            node.bubble.textContent = '';
            node.bubble.dataset.placeholder = '0';
        }
        node.bubble.textContent += ev.content || '';
        scrollChatToBottom();
    } else if (ev.type === 'tool_call' && ev.toolEvent) {
        const box = document.createElement('div');
        box.className = 'tool-box';
        box.innerHTML = `<strong>🔧 Agent 调用工具：${escapeHtml(ev.toolEvent.tool)}</strong>
            <div>参数：<code>${escapeHtml(JSON.stringify(ev.toolEvent.arguments))}</code></div>
            <div>返回：${escapeHtml(ev.toolEvent.resultPreview)}</div>`;
        node.container.appendChild(box);
        scrollChatToBottom();
    } else if (ev.type === 'citation' && ev.citations && ev.citations.length) {
        const box = document.createElement('div');
        box.className = 'citation-box';
        box.innerHTML = `<strong>📎 知识库引用溯源（Top-${ev.citations.length}）</strong>` +
            ev.citations.map(c => `
                <div class="citation-item">
                    <div>[${c.index}] <strong>${escapeHtml(c.fileName)}</strong> · 第 ${c.pageNumber} 页 · 相似度 ${c.score}</div>
                    <div class="muted">${escapeHtml(c.snippet.slice(0, 140))}...</div>
                </div>
            `).join('');
        node.container.appendChild(box);
        scrollChatToBottom();
    } else if (ev.type === 'done') {
        const meta = document.createElement('div');
        meta.className = 'meta-footer';
        const fb = ev.fallbackUsed ? '⚠️ 已触发降级' : '✅ 正常路由';
        meta.innerHTML = `
            <span>模型: ${escapeHtml(ev.model || '')}</span>
            <span>策略: ${escapeHtml(ev.routeReason || '')}</span>
            <span>${fb}</span>
            <span>TTFT: ${ev.ttftMs || 0}ms</span>
            <span>总耗时: ${ev.totalLatencyMs || 0}ms</span>
            <span>TraceId: ${escapeHtml(ev.traceId || '')}</span>
        `;
        node.container.appendChild(meta);
        scrollChatToBottom();
    } else if (ev.type === 'error') {
        node.bubble.textContent = '❌ ' + (ev.content || '请求失败');
    }
}

function appendSimpleMessage(role, text) {
    const wrap = document.createElement('div');
    wrap.className = `msg ${role}`;
    const bubble = document.createElement('div');
    bubble.className = 'msg-bubble';
    bubble.textContent = text;
    wrap.appendChild(bubble);
    document.getElementById('chatMessages').appendChild(wrap);
    scrollChatToBottom();
}

function createAssistantMessageShell() {
    const container = document.createElement('div');
    container.className = 'msg assistant';
    const bubble = document.createElement('div');
    bubble.className = 'msg-bubble';
    bubble.dataset.placeholder = '1';
    bubble.textContent = '思考中...';
    container.appendChild(bubble);
    document.getElementById('chatMessages').appendChild(container);
    scrollChatToBottom();
    return { container, bubble };
}

function scrollChatToBottom() {
    const el = document.getElementById('chatMessages');
    el.scrollTop = el.scrollHeight;
}

async function loadSessions() {
    try {
        const res = await fetch(`/api/chat/sessions?userId=${USER_ID}`).then(r => r.json());
        const list = res.data || [];
        const el = document.getElementById('sessionList');
        el.innerHTML = list.map(s => `
            <div class="session-item ${s.sessionId === currentSessionId ? 'active' : ''}" data-id="${s.sessionId}">
                ${escapeHtml(s.title)}
            </div>
        `).join('');
        el.querySelectorAll('.session-item').forEach(item => {
            item.addEventListener('click', () => openSession(item.dataset.id));
        });
    } catch (_) {}
}

async function openSession(sessionId) {
    currentSessionId = sessionId;
    const res = await fetch(`/api/chat/sessions/${sessionId}/messages`).then(r => r.json());
    const box = document.getElementById('chatMessages');
    box.innerHTML = '';
    (res.data || []).forEach(m => appendSimpleMessage(m.role, m.content));
    loadSessions();
}

// 知识库上传与列表
document.getElementById('btnUpload').addEventListener('click', async () => {
    const fileInput = document.getElementById('fileInput');
    if (!fileInput.files.length) {
        alert('请先选择一个 PDF / MD / TXT 文件');
        return;
    }
    const formData = new FormData();
    formData.append('file', fileInput.files[0]);
    formData.append('department', document.getElementById('deptInput').value);

    const tip = document.getElementById('uploadTip');
    tip.textContent = '上传中...';
    const res = await fetch('/api/knowledge/upload', { method: 'POST', body: formData }).then(r => r.json());
    if (res.code === 200) {
        tip.textContent = `已提交异步解析队列 (docId=${res.data.docId})`;
        fileInput.value = '';
        loadDocuments();
        setTimeout(loadDocuments, 2500);
    } else {
        tip.textContent = '上传失败: ' + res.message;
    }
});

document.getElementById('btnRefreshDocs').addEventListener('click', loadDocuments);

async function loadDocuments() {
    const res = await fetch('/api/knowledge/documents').then(r => r.json());
    const tbody = document.getElementById('docTableBody');
    const docs = res.data || [];
    if (!docs.length) {
        tbody.innerHTML = '<tr><td colspan="7" class="muted">暂无知识库文档，可上传 sample-docs/company-it-handbook.md 体验</td></tr>';
        return;
    }
    tbody.innerHTML = docs.map(d => {
        const badgeClass = d.status === 'COMPLETED' ? 'badge-ok' : (d.status === 'FAILED' ? 'badge-err' : 'badge-warn');
        return `<tr>
            <td>${escapeHtml(d.fileName)}</td>
            <td>${escapeHtml(d.fileType)}</td>
            <td>${escapeHtml(d.department)}</td>
            <td><span class="badge ${badgeClass}">${escapeHtml(d.status)}</span></td>
            <td>${d.chunkCount || 0}</td>
            <td>${(d.createdAt || '').replace('T', ' ')}</td>
            <td><button class="btn-danger-sm" onclick="deleteDoc('${d.docId}')">删除</button></td>
        </tr>`;
    }).join('');
}

window.deleteDoc = async function(docId) {
    if (!confirm('确认删除该文档及其向量索引？')) return;
    await fetch(`/api/knowledge/documents/${docId}`, { method: 'DELETE' });
    loadDocuments();
};

document.getElementById('btnRagSearch').addEventListener('click', async () => {
    const q = document.getElementById('ragQueryInput').value.trim();
    if (!q) return;
    const res = await fetch(`/api/knowledge/search?query=${encodeURIComponent(q)}&topK=4`).then(r => r.json());
    const box = document.getElementById('ragSearchResults');
    const list = res.data || [];
    if (!list.length) {
        box.innerHTML = '<div class="muted">未命中相关文档切片</div>';
        return;
    }
    box.innerHTML = list.map(c => `
        <div class="citation-box">
            <strong>[${c.index}] ${escapeHtml(c.fileName)}（第 ${c.pageNumber} 页 · Score: ${c.score}）</strong>
            <div style="margin-top:4px">${escapeHtml(c.snippet)}</div>
        </div>
    `).join('');
});

// 工单列表
document.getElementById('btnRefreshTickets').addEventListener('click', loadTickets);

async function loadTickets() {
    const res = await fetch('/api/tickets').then(r => r.json());
    const tbody = document.getElementById('ticketTableBody');
    const list = res.data || [];
    tbody.innerHTML = list.map(t => {
        const cls = t.status === 'RESOLVED' ? 'badge-ok' : (t.status === 'IN_PROGRESS' ? 'badge-info' : 'badge-warn');
        return `<tr>
            <td><code>${escapeHtml(t.ticketNo)}</code></td>
            <td>${escapeHtml(t.title)}</td>
            <td>${escapeHtml(t.category)}</td>
            <td>${escapeHtml(t.priority)}</td>
            <td><span class="badge ${cls}">${escapeHtml(t.status)}</span></td>
            <td>${escapeHtml(t.assignee)}</td>
            <td>
                <button class="btn-secondary" style="padding:3px 8px;font-size:12px"
                    onclick="resolveTicket('${t.ticketNo}')">标记已解决</button>
            </td>
        </tr>`;
    }).join('');
}

window.resolveTicket = async function(ticketNo) {
    await fetch(`/api/tickets/${ticketNo}/status?status=RESOLVED`, { method: 'PATCH' });
    loadTickets();
};

// AI 网关监控
document.getElementById('btnRefreshMetrics').addEventListener('click', loadMetrics);

async function loadMetrics() {
    const res = await fetch('/api/metrics/overview').then(r => r.json());
    const d = res.data || {};
    document.getElementById('metricsCards').innerHTML = `
        <div class="metric-card"><div class="metric-label">本地模型</div><div class="metric-value" style="font-size:16px">${escapeHtml(d.activeLocalModel || 'qwen3.5:4b')}</div></div>
        <div class="metric-card"><div class="metric-label">总调用次数</div><div class="metric-value">${d.totalRequests || 0}</div></div>
        <div class="metric-card"><div class="metric-label">成功率</div><div class="metric-value">${d.successRate || 100}%</div></div>
        <div class="metric-card"><div class="metric-label">平均 TTFT 首字延迟</div><div class="metric-value">${d.avgTtftMs || 0} ms</div></div>
        <div class="metric-card"><div class="metric-label">累计 Token 消耗</div><div class="metric-value">${d.totalTokens || 0}</div></div>
        <div class="metric-card"><div class="metric-label">知识库文档 / 切片</div><div class="metric-value">${d.documentCount || 0} / ${d.chunkCount || 0}</div></div>
        <div class="metric-card"><div class="metric-label">待处理工单</div><div class="metric-value">${d.openTicketCount || 0}</div></div>
        <div class="metric-card"><div class="metric-label">云端熔断状态</div><div class="metric-value" style="font-size:16px">${d.cloudCircuitOpen ? '🔴 已熔断' : '🟢 闭合'}</div></div>
    `;

    const logs = d.recentLogs || [];
    document.getElementById('auditTableBody').innerHTML = logs.map(l => `
        <tr>
            <td><code>${escapeHtml(l.traceId)}</code></td>
            <td>${escapeHtml(l.modelName)}</td>
            <td>${escapeHtml(l.routeReason)}</td>
            <td>${l.fallbackUsed ? '<span class="badge badge-warn">降级</span>' : '-'}</td>
            <td>${l.ttftMs} ms</td>
            <td>${l.totalLatencyMs} ms</td>
            <td>${(l.promptTokens || 0) + (l.completionTokens || 0)}</td>
            <td>${l.success ? '<span class="badge badge-ok">成功</span>' : '<span class="badge badge-err">失败</span>'}</td>
        </tr>
    `).join('');
}

function escapeHtml(str) {
    if (str == null) return '';
    return String(str)
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/"/g, '&quot;');
}

loadSessions();
