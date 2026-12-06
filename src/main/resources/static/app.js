const { createApp, ref, reactive, computed, nextTick, onMounted } = Vue;
const { ElMessage, ElMessageBox } = ElementPlus;

const app = createApp({
    setup() {
        const USER_ID = 'demo-user';

        // 登录态与 RBAC
        const authToken = ref(localStorage.getItem('smartdesk_token') || '');
        const currentUser = ref({ username: 'demo-user', displayName: '访客体验账号', role: 'USER', department: 'ALL' });
        const loginDialogVisible = ref(false);
        const loggingIn = ref(false);
        const loginForm = reactive({ username: '', password: '' });

        const authFetch = (url, options = {}) => {
            const headers = { ...(options.headers || {}) };
            if (authToken.value) {
                headers['Authorization'] = `Bearer ${authToken.value}`;
            }
            return fetch(url, { ...options, headers });
        };

        const loadCurrentUser = async () => {
            try {
                const res = await authFetch('/api/auth/me').then(r => r.json());
                if (res.code === 200 && res.data) {
                    currentUser.value = res.data;
                }
            } catch (_) {}
        };

        const submitLogin = async () => {
            if (!loginForm.username.trim() || !loginForm.password) {
                ElMessage.warning('请输入用户名和密码');
                return;
            }
            loggingIn.value = true;
            try {
                const res = await fetch('/api/auth/login', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify(loginForm)
                }).then(r => r.json());
                if (res.code === 200 && res.data) {
                    authToken.value = res.data.token;
                    currentUser.value = res.data.user;
                    localStorage.setItem('smartdesk_token', res.data.token);
                    loginDialogVisible.value = false;
                    ElMessage.success(`已切换为 ${res.data.user.displayName} (${res.data.user.role})`);
                    loadSessions();
                } else {
                    ElMessage.error(res.message || '登录失败');
                }
            } finally {
                loggingIn.value = false;
            }
        };

        const quickLogin = (username, password) => {
            loginForm.username = username;
            loginForm.password = password;
            submitLogin();
        };

        const logout = () => {
            authToken.value = '';
            localStorage.removeItem('smartdesk_token');
            currentUser.value = { username: 'demo-user', displayName: '访客体验账号', role: 'USER', department: 'ALL' };
            loginDialogVisible.value = false;
            ElMessage.info('已切换为访客模式');
            loadSessions();
        };

        const activeTab = ref('chat');
        const currentSessionId = ref(null);
        const sessions = ref([]);

        // 对话状态
        const chatMode = ref('AUTO');
        const routePreference = ref('AUTO');
        const chatInput = ref('');
        const isStreaming = ref(false);
        const messages = ref([]);
        const chatScrollRef = ref(null);

        const starterPrompts = [
            {
                label: '查询报销与差旅标准',
                tag: 'RAG',
                tagType: 'primary',
                prompt: '一线城市出差住宿报销标准和餐补是多少？'
            },
            {
                label: '查询已有工单进度',
                tag: 'Agent',
                tagType: 'success',
                prompt: '帮我查一下工单 TK-20260001 的当前进度和处理人'
            },
            {
                label: '对话自动创建工单',
                tag: 'Agent',
                tagType: 'success',
                prompt: '帮我创建一个高优先级网络工单：MacBook 连公司 VPN 提示证书错误'
            },
            {
                label: '脱敏与隐私本地路由',
                tag: 'Gateway',
                tagType: 'warning',
                prompt: '我的手机号是13812345678，想咨询公司内部薪资保密制度'
            }
        ];

        // 引用抽屉
        const citationDrawerVisible = ref(false);
        const activeCitations = ref([]);
        const highlightedCitationIndex = ref(null);

        // 知识库状态
        const documents = ref([]);
        const loadingDocs = ref(false);
        const uploadDepartment = ref('ALL');
        const docStatusFilter = ref('ALL');
        const docDeptFilter = ref('ALL');
        const docSearch = ref('');
        const docChunksDrawerVisible = ref(false);
        const activeDoc = ref(null);
        const activeDocChunks = ref([]);
        const loadingChunks = ref(false);
        const searchDrawerVisible = ref(false);
        const ragQuery = ref('');
        const searchingRag = ref(false);
        const ragSearchResults = ref([]);

        const docStats = computed(() => {
            const list = documents.value || [];
            const total = list.length;
            const completed = list.filter(d => d.status === 'COMPLETED').length;
            const processing = list.filter(d => d.status === 'PENDING' || d.status === 'PROCESSING').length;
            const failed = list.filter(d => d.status === 'FAILED').length;
            const totalChunks = list.reduce((sum, d) => sum + (d.chunkCount || 0), 0);
            const totalBytes = list.reduce((sum, d) => sum + (d.fileSize || 0), 0);
            return { total, completed, processing, failed, totalChunks, totalBytes };
        });

        const filteredDocuments = computed(() => {
            const kw = docSearch.value.trim().toLowerCase();
            return (documents.value || []).filter(d => {
                if (docStatusFilter.value === 'PROCESSING') {
                    if (d.status !== 'PENDING' && d.status !== 'PROCESSING') return false;
                } else if (docStatusFilter.value !== 'ALL' && d.status !== docStatusFilter.value) {
                    return false;
                }
                if (docDeptFilter.value === 'ALL_PUBLIC' && d.department !== 'ALL') return false;
                if (docDeptFilter.value !== 'ALL' && docDeptFilter.value !== 'ALL_PUBLIC' && d.department !== docDeptFilter.value) {
                    return false;
                }
                if (!kw) return true;
                return (d.fileName || '').toLowerCase().includes(kw)
                    || (d.docId || '').toLowerCase().includes(kw);
            });
        });

        const openDocChunks = async (row) => {
            activeDoc.value = row;
            docChunksDrawerVisible.value = true;
            loadingChunks.value = true;
            activeDocChunks.value = [];
            try {
                const res = await fetch(`/api/knowledge/documents/${row.docId}/chunks`).then(r => r.json());
                activeDocChunks.value = res.data || [];
            } finally {
                loadingChunks.value = false;
            }
        };

        // 工单状态
        const tickets = ref([]);
        const loadingTickets = ref(false);
        const ticketFilter = ref('ALL');
        const ticketCategoryFilter = ref('ALL');
        const ticketSearch = ref('');
        const ticketDetailVisible = ref(false);
        const activeTicket = ref(null);
        const ticketDialogVisible = ref(false);
        const creatingTicket = ref(false);
        const newTicketForm = reactive({
            title: '',
            category: 'IT_SUPPORT',
            priority: 'MEDIUM',
            description: ''
        });

        const ticketStats = computed(() => {
            const list = tickets.value || [];
            const total = list.length;
            const open = list.filter(t => t.status === 'OPEN').length;
            const inProgress = list.filter(t => t.status === 'IN_PROGRESS').length;
            const resolved = list.filter(t => t.status === 'RESOLVED' || t.status === 'CLOSED').length;
            const highOpen = list.filter(t => (t.priority === 'HIGH' || t.priority === 'URGENT') && t.status !== 'RESOLVED' && t.status !== 'CLOSED').length;
            const resolveRate = total === 0 ? 100 : Math.round((resolved / total) * 100);
            return { total, open, inProgress, resolved, highOpen, resolveRate };
        });

        const filteredTickets = computed(() => {
            const kw = ticketSearch.value.trim().toLowerCase();
            return (tickets.value || []).filter(t => {
                if (ticketFilter.value !== 'ALL' && t.status !== ticketFilter.value) {
                    return false;
                }
                if (ticketCategoryFilter.value !== 'ALL' && t.category !== ticketCategoryFilter.value) {
                    return false;
                }
                if (!kw) return true;
                return (t.ticketNo || '').toLowerCase().includes(kw)
                    || (t.title || '').toLowerCase().includes(kw)
                    || (t.description || '').toLowerCase().includes(kw)
                    || (t.assignee || '').toLowerCase().includes(kw);
            });
        });

        const openTicketDetail = (row) => {
            activeTicket.value = row;
            ticketDetailVisible.value = true;
        };

        // 监控状态
        const metrics = ref({});

        const renderMarkdown = (text) => {
            if (!text) return '';
            try {
                const rawHtml = marked.parse(text, { breaks: true });
                if (typeof DOMPurify !== 'undefined') {
                    return DOMPurify.sanitize(rawHtml);
                }
                return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
            } catch {
                return text.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;');
            }
        };

        const scrollToBottom = async () => {
            await nextTick();
            if (chatScrollRef.value) {
                chatScrollRef.value.scrollTop = chatScrollRef.value.scrollHeight;
            }
        };

        const handleTabChange = (tab) => {
            activeTab.value = tab;
            if (tab === 'knowledge') loadDocuments();
            if (tab === 'tickets') loadTickets();
            if (tab === 'metrics') loadMetrics();
        };

        const loadSessions = async () => {
            try {
                const res = await authFetch(`/api/chat/sessions?userId=${encodeURIComponent(currentUser.value.username)}`).then(r => r.json());
                sessions.value = res.data || [];
            } catch (_) {}
        };

        const startNewChat = () => {
            currentSessionId.value = null;
            messages.value = [];
            activeTab.value = 'chat';
        };

        const openSession = async (sessionId) => {
            activeTab.value = 'chat';
            currentSessionId.value = sessionId;
            try {
                const res = await fetch(`/api/chat/sessions/${sessionId}/messages`).then(r => r.json());
                messages.value = (res.data || []).map(m => ({
                    role: m.role,
                    content: m.content,
                    citations: safeParseJson(m.citationsJson, []),
                    toolEvents: safeParseJson(m.toolCallsJson, [])
                }));
                scrollToBottom();
            } catch (e) {
                ElMessage.error('加载历史会话失败');
            }
        };

        const useStarter = (prompt) => {
            chatInput.value = prompt;
            sendMessage();
        };

        const sendMessage = async () => {
            const text = chatInput.value.trim();
            if (!text || isStreaming.value) return;

            chatInput.value = '';
            isStreaming.value = true;
            messages.value.push({ role: 'user', content: text });

            const assistantMsg = reactive({
                role: 'assistant',
                content: '',
                streaming: true,
                citations: [],
                toolEvents: [],
                meta: null
            });
            messages.value.push(assistantMsg);
            scrollToBottom();

            try {
                const resp = await authFetch('/api/chat/stream', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({
                        sessionId: currentSessionId.value,
                        userId: currentUser.value.username,
                        message: text,
                        mode: chatMode.value,
                        routePreference: routePreference.value
                    })
                });

                if (!resp.ok) {
                    throw new Error(`HTTP ${resp.status}`);
                }

                const reader = resp.body.getReader();
                const decoder = new TextDecoder('utf-8');
                let buffer = '';

                while (true) {
                    const { value, done } = await reader.read();
                    if (done) break;
                    buffer += decoder.decode(value, { stream: true });
                    const blocks = buffer.split('\n\n');
                    buffer = blocks.pop() || '';

                    for (const block of blocks) {
                        const dataLine = block.split('\n').find(l => l.startsWith('data:'));
                        if (!dataLine) continue;
                        const ev = JSON.parse(dataLine.slice(5).trim());
                        if (ev.sessionId) currentSessionId.value = ev.sessionId;

                        if (ev.type === 'token') {
                            assistantMsg.content += ev.content || '';
                            scrollToBottom();
                        } else if (ev.type === 'tool_call' && ev.toolEvent) {
                            assistantMsg.toolEvents.push(ev.toolEvent);
                            scrollToBottom();
                        } else if (ev.type === 'citation' && ev.citations) {
                            assistantMsg.citations = ev.citations;
                            scrollToBottom();
                        } else if (ev.type === 'done') {
                            assistantMsg.meta = {
                                model: ev.model,
                                routeReason: ev.routeReason,
                                fallbackUsed: ev.fallbackUsed,
                                cacheHit: ev.cacheHit,
                                rewrittenQuery: ev.rewrittenQuery,
                                ttftMs: ev.ttftMs,
                                totalLatencyMs: ev.totalLatencyMs,
                                traceId: ev.traceId
                            };
                        } else if (ev.type === 'error') {
                            assistantMsg.content = `请求异常：${ev.content || '服务暂不可用'}`;
                        }
                    }
                }
                loadSessions();
            } catch (err) {
                assistantMsg.content = `请求失败：${err.message}`;
            } finally {
                assistantMsg.streaming = false;
                isStreaming.value = false;
                scrollToBottom();
            }
        };

        const submitFeedback = async (msg, idx, rating) => {
            let reason = '';
            if (rating < 0) {
                try {
                    const promptRes = await ElMessageBox.prompt('可选：告诉我们回答不准确的地方，用于后续调优', '记录 Bad Case', {
                        confirmButtonText: '提交反馈',
                        cancelButtonText: '跳过',
                        inputPlaceholder: '例如：未命中正确文档 / 回答偏题'
                    });
                    reason = promptRes.value || '';
                } catch (_) {
                    return;
                }
            }
            const prevUserMsg = idx > 0 && messages.value[idx - 1].role === 'user' ? messages.value[idx - 1].content : '';
            const res = await authFetch('/api/feedback', {
                method: 'POST',
                headers: { 'Content-Type': 'application/json' },
                body: JSON.stringify({
                    traceId: msg.meta?.traceId || 'NONE',
                    sessionId: currentSessionId.value,
                    rating,
                    reason,
                    question: prevUserMsg,
                    answer: msg.content,
                    modelUsed: msg.meta?.model || ''
                })
            }).then(r => r.json());
            if (res.code === 200) {
                msg.feedback = rating;
                ElMessage.success(rating > 0 ? '感谢反馈' : '已记录至 Bad Case 列表');
            }
        };

        const openCitationDrawer = (citations, idx) => {
            activeCitations.value = citations || [];
            highlightedCitationIndex.value = idx;
            citationDrawerVisible.value = true;
        };

        // 知识库逻辑
        const loadDocuments = async () => {
            loadingDocs.value = true;
            try {
                const res = await fetch('/api/knowledge/documents').then(r => r.json());
                documents.value = res.data || [];
            } finally {
                loadingDocs.value = false;
            }
        };

        const handleFileUpload = async (option) => {
            const formData = new FormData();
            formData.append('file', option.file);
            formData.append('department', uploadDepartment.value);
            try {
                const res = await fetch('/api/knowledge/upload', {
                    method: 'POST',
                    body: formData
                }).then(r => r.json());
                if (res.code === 200) {
                    ElMessage.success('上传成功，已进入异步解析队列');
                    loadDocuments();
                    setTimeout(loadDocuments, 2500);
                } else {
                    ElMessage.error(res.message || '上传失败');
                }
            } catch (e) {
                ElMessage.error('上传异常：' + e.message);
            }
        };

        const deleteDoc = async (row) => {
            try {
                await ElMessageBox.confirm(`确认删除文档《${row.fileName}》及其向量索引？`, '删除确认', {
                    type: 'warning'
                });
                const res = await authFetch(`/api/knowledge/documents/${row.docId}`, { method: 'DELETE' }).then(r => r.json());
                if (res.code !== 200) {
                    ElMessage.error(res.message || '删除失败');
                    return;
                }
                ElMessage.success('已删除');
                loadDocuments();
            } catch (_) {}
        };

        const runHybridSearch = async () => {
            if (!ragQuery.value.trim()) return;
            searchingRag.value = true;
            try {
                const res = await authFetch(`/api/knowledge/search?query=${encodeURIComponent(ragQuery.value.trim())}&topK=4`)
                    .then(r => r.json());
                ragSearchResults.value = res.data || [];
            } finally {
                searchingRag.value = false;
            }
        };

        // 工单逻辑（拉取全量工单以保证顶部统计卡始终准确，状态与分类在前端即时筛选）
        const loadTickets = async () => {
            loadingTickets.value = true;
            try {
                const res = await fetch('/api/tickets?status=ALL').then(r => r.json());
                tickets.value = res.data || [];
            } finally {
                loadingTickets.value = false;
            }
        };

        const submitNewTicket = async () => {
            if (!newTicketForm.title.trim() || !newTicketForm.description.trim()) {
                ElMessage.warning('请填写标题和详细说明');
                return;
            }
            creatingTicket.value = true;
            try {
                const res = await fetch('/api/tickets', {
                    method: 'POST',
                    headers: { 'Content-Type': 'application/json' },
                    body: JSON.stringify({ userId: USER_ID, ...newTicketForm })
                }).then(r => r.json());
                if (res.code === 200) {
                    ElMessage.success(`工单 ${res.data.ticketNo} 已创建`);
                    ticketDialogVisible.value = false;
                    newTicketForm.title = '';
                    newTicketForm.description = '';
                    loadTickets();
                } else {
                    ElMessage.error(res.message || '创建失败');
                }
            } finally {
                creatingTicket.value = false;
            }
        };

        const changeTicketStatus = async (ticketNo, status) => {
            const res = await fetch(`/api/tickets/${ticketNo}/status?status=${status}`, { method: 'PATCH' }).then(r => r.json());
            ElMessage.success('工单状态已更新');
            if (activeTicket.value && activeTicket.value.ticketNo === ticketNo && res.data) {
                activeTicket.value = res.data;
            }
            loadTickets();
        };

        // 监控逻辑
        const loadMetrics = async () => {
            const res = await fetch('/api/metrics/overview').then(r => r.json());
            metrics.value = res.data || {};
        };

        // 工具函数
        const safeParseJson = (str, fallback) => {
            if (!str) return fallback;
            try { return JSON.parse(str); } catch { return fallback; }
        };

        const formatTime = (t) => (t ? String(t).replace('T', ' ').slice(0, 19) : '-');
        const formatBytes = (bytes) => {
            const n = Number(bytes || 0);
            if (n < 1024) return `${n} B`;
            if (n < 1024 * 1024) return `${(n / 1024).toFixed(1)} KB`;
            return `${(n / (1024 * 1024)).toFixed(2)} MB`;
        };
        const docStatusType = (s) => (s === 'COMPLETED' ? 'success' : (s === 'FAILED' ? 'danger' : 'warning'));
        const docStatusLabel = (s) => ({ PENDING: '待解析', PROCESSING: '解析中', COMPLETED: '已就绪', FAILED: '解析失败' }[s] || s);
        const deptLabel = (d) => ({ ALL: '全员可见', 'R&D': '研发部', FINANCE: '财务部' }[d] || d);
        const ticketStatusType = (s) => (s === 'RESOLVED' ? 'success' : (s === 'IN_PROGRESS' ? 'primary' : 'warning'));
        const priorityType = (p) => (p === 'URGENT' || p === 'HIGH' ? 'danger' : (p === 'MEDIUM' ? 'warning' : 'info'));
        const categoryLabel = (c) => ({ NETWORK: '网络/VPN', ACCESS: '权限申请', FINANCE_SYS: '财务系统', IT_SUPPORT: 'IT 支持' }[c] || c);
        const priorityLabel = (p) => ({ URGENT: '紧急', HIGH: '高', MEDIUM: '中', LOW: '低' }[p] || p);
        const statusLabel = (s) => ({ OPEN: '待处理', IN_PROGRESS: '处理中', RESOLVED: '已解决', CLOSED: '已关闭' }[s] || s);
        const ticketStepActive = (s) => (s === 'RESOLVED' || s === 'CLOSED' ? 3 : (s === 'IN_PROGRESS' ? 2 : 1));

        onMounted(() => {
            loadCurrentUser().then(loadSessions);
        });

        return {
            authToken, currentUser, loginDialogVisible, loggingIn, loginForm, submitLogin, quickLogin, logout,
            activeTab, currentSessionId, sessions,
            chatMode, routePreference, chatInput, isStreaming, messages, chatScrollRef, starterPrompts,
            citationDrawerVisible, activeCitations, highlightedCitationIndex,
            documents, loadingDocs, uploadDepartment, docStatusFilter, docDeptFilter, docSearch, docStats, filteredDocuments,
            docChunksDrawerVisible, activeDoc, activeDocChunks, loadingChunks, openDocChunks,
            searchDrawerVisible, ragQuery, searchingRag, ragSearchResults,
            tickets, loadingTickets, ticketFilter, ticketCategoryFilter, ticketSearch, ticketStats, filteredTickets,
            ticketDetailVisible, activeTicket, openTicketDetail,
            ticketDialogVisible, creatingTicket, newTicketForm,
            metrics,
            renderMarkdown, handleTabChange, startNewChat, openSession, useStarter, sendMessage, submitFeedback, openCitationDrawer,
            loadDocuments, handleFileUpload, deleteDoc, runHybridSearch,
            loadTickets, submitNewTicket, changeTicketStatus,
            loadMetrics, formatTime, formatBytes, docStatusType, docStatusLabel, deptLabel, ticketStatusType, priorityType,
            categoryLabel, priorityLabel, statusLabel, ticketStepActive
        };
    }
});

for (const [key, component] of Object.entries(ElementPlusIconsVue)) {
    app.component(key, component);
}

app.use(ElementPlus).mount('#app');
