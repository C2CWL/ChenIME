-- 不再根据是否在用户词典附加星号或整句符号。
-- 旧行为：user_phrase 追加 "*"，sentence 追加 "∞"。
-- 当前方案未挂载本滤镜；保留空实现，避免旧配置重新挂上后又把标记画出来。

local M = {}

function M.init(env)
end

function M.func(input, env)
    for cand in input:iter() do
        yield(cand)
    end
end

return M
