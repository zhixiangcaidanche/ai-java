import axios from 'axios';

// 设置请求超时时间
axios.defaults.timeout = 100000;

// 定义获取所有数据的方法
export const ollamaHealth = () => {
    return axios.get(`http://localhost:8080/api/ollama/health`);
}