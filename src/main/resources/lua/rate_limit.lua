-- Redis + Lua 滑动窗口 QPS 限流脚本
-- KEYS[1]: rate limit key (e.g. ai:ratelimit:qps:demo-user)
-- ARGV[1]: window size in seconds (e.g. 1)
-- ARGV[2]: max requests allowed in window
local key = KEYS[1]
local window = tonumber(ARGV[1])
local limit = tonumber(ARGV[2])

local current = redis.call('INCR', key)
if current == 1 then
    redis.call('EXPIRE', key, window)
end

if current > limit then
    return 0
end
return 1
