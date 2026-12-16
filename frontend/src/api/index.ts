import axios from 'axios';

// 设置请求超时时间
axios.defaults.timeout = 100000;

// 健康检查：注意正确拼写 health，不是 heatlh
export const ollamaHealth = () => {
    return axios.get(`http://localhost:8080/ollama/health`);
}
export const deleteModel = (modelName: string) => {
    return axios.post('http://localhost:8080/ollama/deleteModel', null, {
        params: {
            modelName: modelName
        }
    });
}
export const getLocalModels = () => {
    // ⭐ 改:用专门的本地模型接口(不是 Ollama Hub 全网)
    return axios.get('http://localhost:8080/ollama/localModels');
}
// ========== ⭐ 历史讨论接口 ==========
export const getDiscussionHistory = () => {
    return axios.get('http://localhost:8080/api/discussion/history');
}
export const getDiscussionMessages = (id: string) => {
    return axios.get(`http://localhost:8080/api/discussion/${id}/messages`);
}