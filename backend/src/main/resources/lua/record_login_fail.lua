--[[

  登录失败计数原子脚本（计数 + TTL + 索引登记，一次执行完成）

  KEYS[1] = 失败计数键（elective:auth:fail:account:{username}:{ip} 或 elective:auth:fail:ip:{ip}）
  KEYS[2] = 失败计数索引（ZSET：member=计数键全名，score=到期时刻毫秒）
  ARGV[1] = 锁定窗口时长（秒）
  ARGV[2] = 当前时间（epoch 毫秒）
  返回值  = 累加后的失败次数

  设计说明：
    1. INCR 与 EXPIRE 若拆分为两条命令，一旦在两者之间发生连接中断，
       Key 会已创建却未设置 TTL，导致该账号被永久锁定。合并为脚本可规避该风险。
    2. 仅在首次失败（计数为 1）时设置过期时间，后续失败不续期，
       防止攻击者通过慢速重试无限延长尝试窗口。
    3. 索引登记也放在脚本内：管理端的「列出/解除」依赖这份索引，
       若索引与计数分开写，就可能出现「计数在、索引没有」的记录，
       管理员看到的是残缺的锁定列表。
]]
local failKey = KEYS[1]
local indexKey = KEYS[2]
local ttlSeconds = tonumber(ARGV[1])
local nowMillis = tonumber(ARGV[2])

local count = redis.call('INCR', failKey)

local expireAt
if count == 1 then
    redis.call('EXPIRE', failKey, ttlSeconds)
    expireAt = nowMillis + ttlSeconds * 1000
else
    -- 后续失败不续期，所以索引的到期时刻必须跟随计数键的真实剩余时间，
    -- 不能在每次失败时都加一个完整窗口（那会让管理端显示的剩余时间越来越长）
    local pttl = redis.call('PTTL', failKey)
    if pttl == nil or pttl < 0 then
        -- 计数键没有 TTL：历史遗留或被人工改过（例如手工 SET 未带 EX）。
        -- 这里补设一次，否则既会把账号永久锁定，索引里也没有可用的到期时刻
        redis.call('EXPIRE', failKey, ttlSeconds)
        expireAt = nowMillis + ttlSeconds * 1000
    else
        expireAt = nowMillis + pttl
    end
end

-- ZADD 是幂等的：同一 member 重复登记只会更新 score，不会产生重复条目，
-- 因此这里无需先判断索引里是否已存在
redis.call('ZADD', indexKey, expireAt, failKey)

if count == 1 then
    -- 开启新窗口时顺带清理过期索引，避免索引无限增长。
    -- 只在 count == 1 做：频率低（每个窗口一次），不会给热路径增加成本
    redis.call('ZREMRANGEBYSCORE', indexKey, '-inf', nowMillis)
end

return count
