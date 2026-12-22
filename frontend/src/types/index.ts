// TypeScript 类型定义：业务实体、DTO 与接口返回值
/** 用户信息 */
export interface UserInfo {
  /** 用户唯一标识 */
  id: string
  /** 登录账号 */
  username: string
  nickname: string
  /** 已绑定邮箱，未绑定为空 */
  email?: string
  /** 角色编码列表，如管理员与普通用户 */
  roles: string[]
  /** 角色中文名，用于界面展示 */
  roleNames?: string[]
  /** 权限编码列表，路由守卫与按钮级控制均基于此判断 */
  permissions: string[]
}

/** 统一分页查询参数 */
export interface PageQuery {
  /** 当前页码 */
  page?: number
  /** 每页条数 */
  size?: number
  /** search_after 深分页游标，首页不传；传上一页响应的 searchAfter */
  searchAfter?: string
}

/** 统一分页响应结构 */
export interface PageVO<T> {
  /** 当前页数据 */
  records: T[]
  /** 满足条件的总记录数 */
  total: number
  /** 当前页码 */
  page: number
  /** 每页条数 */
  size: number
  /** search_after 深分页游标：下一页请求时原样回传 */
  searchAfter?: string
}

/** 活动创建请求 */
export interface ActivitySaveDTO {
  /** 活动标题 */
  title: string
  description?: string
  /** 面向参与者的活动介绍（可手写，留空则可由 AI 生成） */
  introduction?: string
  /** 活动开始时间 */
  startTime?: string
  /** 活动结束时间 */
  endTime?: string
  /** 活动地点 */
  location?: string
  /** 活动属性标签: sports运动 art艺术 academic学术 public_welfare公益 social社交 entertainment娱乐 other其他 */
  tag: string
  /** 预计参与人数 */
  expectedCount?: number
  /** 参与成员的用户 ID 列表 */
  memberIds?: string[]
}

/** 物料项 */
export interface MaterialVO {
  /** 物料 ID，AI 草稿阶段可能为空 */
  id: string
  /** 物料名称 */
  name: string
  /** 数量 */
  quantity: number
  /** 计量单位（个、箱、份等） */
  unit: string
  /** 单价，用于估算预算 */
  unitPrice?: number
  /** 备注说明 */
  remark?: string
}

/** 任务 */
export interface TaskVO {
  /** 任务 ID */
  id: string
  /** 任务标题 */
  title: string
  description?: string
  /** 负责人用户 ID */
  assigneeId?: string
  /** 负责人昵称 */
  assigneeName?: string
  /** 截止时间 */
  deadline?: string
  /** 任务状态码（由后端定义，如未开始/进行中/已完成） */
  status: number
}

/** 活动详情 */
export interface ActivityVO {
  id: string
  creatorId?: string
  /** 创建人昵称 */
  creatorName?: string
  creatorid: string
  title: string
  description?: string
  /** 面向参与者的活动介绍 */
  introduction?: string
  /** 活动开始时间 */
  startTime?: string
  /** 活动结束时间 */
  endTime?: string
  /** 活动地点 */
  location?: string
  /** 预计参与人数 */
  expectedCount?: number
  /** 活动属性标签编码 */
  tag?: string
  /** 活动属性标签中文名 */
  tagName?: string
  /** 参与成员昵称列表 */
  memberNames?: string[]
  /** 参与成员 ID 列表（含创建人） */
  memberIds?: string[]
  /** 活动状态码（进行中/已结束/已取消等，由后端定义） */
  status: number
  /** AI 草稿流程状态码 */
  draftStatus?: number
  /** 任务分工是否已通知成员: 0否 1是（全局标志，通知后按钮置灰） */
  tasksNotified?: number
  /** AI 生成的活动策划内容 */
  planContent?: string
  /** 活动结束后生成的复盘总结 */
  reviewContent?: string
  /** 物料清单 */
  materials?: MaterialVO[]
  /** 任务分工列表 */
  tasks?: TaskVO[]
  /** 活动创建时间 */
  createTime: string
}

/** 活动全文搜索结果（报名问卷页搜索活动） */
export interface ActivitySearchVO {
  /** 活动 ID */
  id: string
  /** 活动标题 */
  title: string
  description?: string
  introduction?: string
  /** 活动开始时间 */
  startTime?: string
  /** 活动结束时间 */
  endTime?: string
  /** 活动地点 */
  location?: string
  /** 活动属性标签编码 */
  tag?: string
  /** 活动属性标签中文名 */
  tagName?: string
  /** 对应报名问卷 ID，为空表示该活动暂未开放报名 */
  questionnaireId?: string
  /** 活动封面图 URL */
  coverImage?: string
}

/** 任务派发请求 */
export interface TaskAssignDTO {
  /** 所属活动 ID，AI 草稿阶段可为空 */
  activityId?: string
  /** 任务标题 */
  title: string
  description?: string
  /** 负责人用户 ID */
  assigneeId?: string
  /** 负责人昵称 */
  assigneeName?: string
  /** 截止时间 */
  deadline?: string
}

/** 问卷 */
export interface QuestionnaireVO {
  /** 问卷 ID */
  id: string
  /** 所属活动 ID */
  activityid: string
  /** 所属活动标题 */
  activityTitle?: string
  /** 面向参与者的活动介绍（报名页展示） */
  introduction?: string
  /** 活动开始时间 */
  startTime?: string
  /** 活动结束时间 */
  endTime?: string
  /** 活动地点 */
  location?: string
  /** 问卷类型编码（由后端定义） */
  type?: number
  /** 问卷标题 */
  title: string
  description?: string
  /** 封面图 URL */
  coverImage?: string
  /** 题目定义（JSON 字符串，需前端解析） */
  questions?: string
  /** 问卷状态码（未发布/已发布/已截止等，由后端定义） */
  status: number
  /** 已收到的报名答卷数 */
  responseCount?: number
  /** 活动属性标签编码 */
  activityTag?: string
  /** 活动属性标签中文名 */
  activityTagName?: string
  /** 点赞数 */
  likeCount?: number
  /** 当前用户是否已点赞 */
  liked?: boolean
  /** 当前用户是否已报名 */
  registered?: boolean
  /** 创建时间 */
  createTime: string
}

/** 报名人员明细 */
export interface QuestionnaireResponseVO {
  /** 答卷 ID */
  id: string
  /** 报名人用户 ID */
  respondentId?: string
  /** 报名人昵称 */
  respondentName?: string
  /** 答卷内容（JSON 字符串） */
  answer?: string
  /** 报名状态码（待审核/已通过等，由后端定义） */
  status: number
  /** 提交时间 */
  submitTime?: string
}

/** 选项及其被选择的次数 */
export interface OptionCount {
  /** 选项文案 */
  label: string
  /** 被选择次数 */
  count: number
}

/** 单题答卷统计：选择题给选项次数（柱状图），填空题给原文（词云） */
export interface QuestionStat {
  /** 题目标题 */
  question: string
  /** 题目类型：single 单选、multiple 多选、text 填空 */
  type: 'single' | 'multiple' | 'text'
  /** 该题有效作答人数 */
  answeredCount: number
  /** 选项统计，按问卷中选项顺序排列，未被选择的选项计数为 0 */
  options?: OptionCount[]
  /** 填空原文，供前端分词生成词云 */
  textAnswers?: string[]
}

/** 报名统计看板 */
export interface ResponseStatisticsVO {
  /** 报名总人数 */
  total: number
  /** 各报名状态的条目数，键为状态码 */
  byStatus: Record<number, number>
  /** 按日期统计的报名数，用于绘制趋势图 */
  timeline: { date: string; count: number }[]
  /** 按题目维度的统计；问卷未配置题目时为空数组 */
  questions?: QuestionStat[]
}

/** 活动事件记录 */
export interface ActivityEventLogVO {
  /** 记录 ID */
  id: string
  /** 所属活动 ID */
  activityId: string
  /** 事件类型码（由后端定义） */
  eventType: number
  /** 事件内容描述 */
  content: string
  /** 事件实际发生时间 */
  occurredAt?: string
  /** 记录人用户 ID */
  recorderId?: string
  /** 记录人昵称 */
  recorderName?: string
  /** 记录创建时间 */
  createTime?: string
}

/** 我的任务（个人分工） */
export interface MyTaskVO {
  /** 任务 ID */
  id: string
  /** 所属活动 ID */
  activityid: string
  /** 所属活动标题 */
  activityTitle?: string
  /** 任务标题 */
  title: string
  description?: string
  /** 负责人用户 ID */
  assigneeId?: string
  /** 负责人昵称 */
  assigneeName?: string
  /** 截止时间 */
  deadline?: string
  /** 任务状态码（由后端定义，如未开始/进行中/已完成） */
  status: number
  /** 创建时间 */
  createTime: string
}

/** 站内消息 */
export interface MessageVO {
  /** 消息 ID */
  id: string
  /** 接收人用户 ID */
  userid: string
  /** 消息标题 */
  title: string
  /** 消息类型编码 */
  msgType?: string
  /** 消息类型名称，由后端返回 */
  typeLabel?: string
  /** 消息正文 */
  content?: string
  /** 关联活动 ID，跳转活动页时使用 */
  activityId?: string
  /** 阅读状态：0 未读 1 已读 */
  readStatus: number
  /** 消息创建时间 */
  createTime: string
}

/** 定时提醒 */
export interface ReminderVO {
  /** 提醒 ID */
  id: string
  /** 所属活动 ID */
  activityId: string
  /** 提醒标题 */
  title: string
  /** 提醒内容 */
  content?: string
  /** 提醒对象昵称 */
  targetUserName?: string
  /** 计划触发时间 */
  triggerTime: string
  /** 0待触发 1已发送 2已取消 3发送失败 */
  status: number
  /** 创建时间 */
  createTime: string
}

/** 提醒更新请求（创建者自定义提醒时间/标题/内容，字段可选，非空才更新） */
export interface ReminderUpdateDTO {
  /** 提醒标题，不传表示不修改 */
  title?: string
  /** 提醒内容，不传表示不修改 */
  content?: string
  /** 新的触发时间，不传表示不修改 */
  triggerTime?: string
}

/** 提醒创建请求（活动创建者自定义定时提醒） */
export interface ReminderCreateDTO {
  /** 所属活动 ID */
  activityId: string
  /** 提醒标题 */
  title: string
  /** 提醒内容 */
  content?: string
  /** 提醒对象用户 ID */
  targetUserId?: string
  /** 提醒对象昵称 */
  targetUserName?: string
  /** 计划触发时间 */
  triggerTime: string
}

/** 用户（成员选择器） */
export interface UserSimpleVO {
  /** 用户 ID */
  id: string
  /** 登录账号 */
  username: string
  /** 昵称，选择器展示用 */
  nickname: string
  /** 账号状态：1 启用 0 禁用 */
  status?: number
}

/** 登录响应 */
export interface LoginVO {
  /** 鉴权令牌，后续请求以 Bearer 方式携带 */
  token: string
  /** 用户 ID */
  id: string
  /** 登录账号 */
  username: string
  /** 昵称 */
  nickname: string
  /** 已绑定邮箱，未绑定为空 */
  email?: string
  /** 角色编码列表 */
  roles: string[]
  /** 角色中文名列表 */
  roleNames: string[]
  /** 权限编码列表 */
  permissions: string[]
}

/** 后台用户列表项 */
export interface UserAdminVO {
  /** 用户 ID */
  id: string
  /** 登录账号 */
  username: string
  /** 昵称 */
  nickname: string
  /** 账号状态：1 启用 0 禁用 */
  status: number
  /** 已分配的角色 ID 列表 */
  roleIds: string[]
  /** 角色编码列表 */
  roleCodes: string[]
  /** 角色中文名列表 */
  roleNames: string[]
  /** 注册时间 */
  createTime: string
}

/** 角色 */
export interface RoleVO {
  /** 角色 ID */
  id: string
  /** 角色编码（唯一，创建后不可修改） */
  code: string
  /** 角色中文名 */
  name: string
  /** 角色说明 */
  description?: string
  /** 是否内置角色：1 是 0 否（内置角色不允许删除） */
  builtin: number
  /** 角色拥有的权限编码 */
  permissionCodes: string[]
  /** 关联用户数 */
  userCount: number
}

/** 权限项 */
export interface PermissionVO {
  /** 权限编码，如 activity:view */
  code: string
  /** 权限中文名 */
  name: string
  /** 所属分组名，前端按组聚合展示 */
  groupName: string
  /** 同组内排序值，越小越靠前 */
  sort: number
}

/** AI 生成内容配置（发起人勾选需要 AI 生成的内容项） */
export interface GenerateOptions {
  /** 是否生成任务分工 */
  tasks?: boolean
  /** 是否生成物料清单 */
  materials?: boolean
  /** 是否生成报名问卷 */
  questionnaire?: boolean
  /** 是否生成定时提醒 */
  reminders?: boolean
  /** 是否生成活动介绍 */
  introduction?: boolean
}

/** 问卷题目草稿 */
export interface QuestionDraft {
  /** 题干 */
  title: string
  /** 题型：single 单选，multiple 多选，text 文本题 */
  type: 'single' | 'multiple' | 'text'
  /** 是否必填 */
  required?: boolean
  /** 选项列表，文本题不需要 */
  options?: string[]
}

/** 提醒规则草稿 */
export interface ReminderDraft {
  /** 提醒标题 */
  title: string
  /** 提醒内容 */
  content?: string
  /** 提醒对象用户 ID */
  targetUserId?: string
  /** 提醒对象昵称 */
  targetUserName?: string
  /** 计划触发时间 */
  triggerTime?: string
}

/** AI 生成内容草稿（待发起人确认/编辑） */
export interface ActivityDraftVO {
  /** 本次生成的内容项 */
  options?: GenerateOptions
  /** 活动策划内容 */
  planContent?: string
  /** 面向参与者的活动介绍（AI 生成，可在确认前编辑） */
  introduction?: string
  /** 物料清单草稿 */
  materials?: MaterialVO[]
  /** 问卷题目草稿 */
  questions?: QuestionDraft[]
  /** 报名问卷封面图 URL（创建者在草稿阶段直接设置） */
  coverImage?: string
  /** 任务分工草稿 */
  tasks?: TaskAssignDTO[]
  /** 提醒规则草稿 */
  reminders?: ReminderDraft[]
}

/** 活动资料文件 */
export interface ActivityFileVO {
  /** 文件记录 ID */
  id: string
  /** 所属活动 ID */
  activityId: string
  /** 文件名 */
  name: string
  /** 文件说明 */
  description?: string
  /** 扩展名（如 pdf、docx） */
  ext?: string
  /** 文件大小（字节） */
  size: number
  /** 上传人用户 ID */
  uploaderId?: string
  /** 上传人昵称 */
  uploaderName?: string
  /** 文件 SHA-256 校验值 */
  sha256?: string
  /** 文件访问/下载地址 */
  url: string
  /** 当前用户是否可删除（创建人可删全部，成员仅可删自传） */
  canDelete?: boolean
  /** 上传时间 */
  createTime: string
}

/** 单文件直传结果 */
export interface FileUploadVO {
  /** 文件记录 ID，临时上传（如封面图）可能为空 */
  id?: string
  /** 文件名 */
  name: string
  /** 文件大小（字节） */
  size: number
  /** 可访问的文件 URL */
  url: string
}

/** 分片上传会话 */
export interface ChunkInitVO {
  /** 上传会话 ID */
  uploadId: string
  /** 每片字节数 */
  chunkSize: number
  /** 分片总数 */
  totalChunks: number
  /** 是否命中秒传：true 时无需上传任何分片 */
  instant?: boolean
  /** 秒传命中的已有文件记录 ID */
  fileId?: string | null
}

/** 分片上传进度（断点续传查询结果） */
export interface ChunkStatusVO {
  /** 上传会话 ID */
  uploadId: string
  /** 文件名 */
  fileName: string
  /** 文件总大小（字节） */
  fileSize: number
  /** 每片字节数 */
  chunkSize: number
  /** 分片总数 */
  totalChunks: number
  /** 已成功上传的分片索引 */
  uploadedChunks: number[]
  /** 服务端是否已完成合并 */
  merged: boolean
}

/** 大屏活动状态分布项 */
export interface DashboardStatusItem {
  /** 状态名称 */
  name: string
  /** 该状态下的活动数 */
  value: number
}

/** 大屏报名趋势项 */
export interface DashboardTrendItem {
  /** 日期 */
  date: string
  /** 当日报名数 */
  count: number
}

/** 大屏实时动态项（由 Kafka 消息生成） */
export interface DashboardEventItem {
  /** 动态类型 */
  type: string
  /** 动态内容 */
  content: string
  /** 发生时间 */
  time: string
}

/** 数据大屏概览（仅当前登录账号相关数据） */
export interface DashboardOverviewVO {
  /** 活动总数 */
  activityTotal: number
  /** 进行中活动数 */
  runningCount: number
  /** 已结束活动数 */
  completedCount: number
  /** 待开始活动数 */
  pendingCount: number
  /** 已取消活动数 */
  cancelledCount: number
  /** 报名总人数 */
  registrationTotal: number
  /** 任务总数 */
  taskTotal: number
  /** 已完成任务数 */
  taskCompleted: number
  /** 任务完成率（百分比数值） */
  taskCompletionRate: number
  /** 我的待办事项数 */
  myTodoCount: number
  /** 我的提醒数 */
  reminderCount: number
  /** 未读消息数 */
  unreadMessages: number
  /** 活动状态分布，用于饼图/环形图 */
  statusDistribution: DashboardStatusItem[]
  /** 报名趋势，用于折线图 */
  registrationTrend: DashboardTrendItem[]
  /** 最近实时动态 */
  recentEvents: DashboardEventItem[]
}

/** 聊天消息类型：text 文本、image 图片、voice 语音 */
export type ChatMessageType = 'text' | 'image' | 'voice'

/** 活动群聊消息 */
export interface ChatMessageVO {
  /** 消息 ID */
  id: string
  /** 所属活动 ID */
  activityId: string
  /** 发送人用户 ID */
  senderId: string
  /** 发送人昵称 */
  senderName: string
  /** 消息类型：text 文本、image 图片、voice 语音 */
  type: ChatMessageType
  /** 消息正文；图片/语音消息可作为补充说明 */
  content: string
  /** 图片或语音的访问地址（文本消息为空） */
  mediaUrl?: string
  /** 语音时长（秒），仅语音消息有值 */
  duration?: number
  /** 发送时间 */
  createTime: string
}

/** 日志类型：operation 操作日志，login 登录日志，api 接口日志，exception 异常日志，audit 审计日志 */
export type LogType = 'operation' | 'login' | 'api' | 'exception' | 'audit'

/** 系统日志行 */
export interface SysLogVO {
  /** 日志 ID */
  id: string
  logType: LogType
  /** 业务模块名 */
  module?: string
  /** 操作描述 */
  operation?: string
  /** HTTP 方法 */
  method?: string
  /** 请求地址 */
  requestUri?: string
  /** 请求参数（已脱敏） */
  requestParams?: string
  /** 响应内容（截断） */
  responseBody?: string
  /** 操作用户 ID */
  userId?: string
  /** 操作用户昵称 */
  userName?: string
  /** 客户端 IP */
  ip?: string
  /** 客户端信息（浏览器与系统标识） */
  client?: string
  /** HTTP 状态码 */
  statusCode?: number
  /** 耗时（毫秒） */
  duration?: number
  /** 1 成功 0 失败 */
  success: number
  /** 失败原因，成功时为空 */
  errorMsg?: string
  /** 日志记录时间 */
  createTime: string
}

/** 日志概览统计 */
export interface LogOverviewVO {
  /** 累计接口调用数 */
  totalCalls: number
  /** 今日接口调用数 */
  todayCalls: number
  /** 异常日志数 */
  exceptionCount: number
  /** 慢请求数 */
  slowCount: number
  /** 登录失败次数 */
  loginFailCount: number
  /** 在线用户数 */
  onlineUsers: number
}

/** 日志分页查询参数 */
export interface LogQuery extends PageQuery {
  /** 日志类型，空表示不过滤 */
  logType?: string
  /** 业务模块筛选 */
  module?: string
  /** 关键字（匹配操作描述、请求地址等） */
  keyword?: string
  /** yyyy-MM-dd HH:mm:ss */
  startTime?: string
  /** yyyy-MM-dd HH:mm:ss */
  endTime?: string
}

/** 日志行为分析：热门活动条目 */
export interface LogHotActivityVO {
  /** 活动 ID */
  activityId: string
  /** 活动名称 */
  activityName: string
  /** 访问次数 */
  visitCount: number
}

/** 日志行为分析：小时活跃度 */
export interface LogActiveHourVO {
  /** 小时（0-23） */
  hour: number
  /** 该时段的访问总数 */
  total: number
}

/** 日志行为分析结果 */
export interface LogBehaviorVO {
  /** 统计天数 */
  days: number
  /** 热门活动条目 */
  hotActivities: LogHotActivityVO[]
  /** 各小时的活跃度分布 */
  activeHours: LogActiveHourVO[]
}

/** 日志相关推荐：推荐活动条目 */
export interface LogRelatedActivityVO {
  /** 关联活动 ID */
  activityId: string
  /** 关联活动名称 */
  activityName: string
  /** 与当前活动的共同浏览次数 */
  coViewCount: number
}

/** 日志相关推荐结果 */
export interface LogRecommendationVO {
  /** 作为推荐依据的活动 ID */
  activityId: string
  /** 作为推荐依据的活动名称 */
  activityName: string
  /** 推荐出的相关活动列表 */
  items: LogRelatedActivityVO[]
}

/** 全局搜索命中的单条业务数据 */
export interface GlobalSearchItemVO {
  /** 业务主键 */
  id: string
  /** 标题 */
  title: string
  /** 关键词附近的摘要 */
  snippet?: string
  /** 前端跳转路径 */
  route: string
  /** 状态、时间、地点、负责人等辅助信息 */
  meta?: string
}

/** 全局搜索结果分组 */
export interface GlobalSearchGroupVO {
  /** 模块编码：activity / questionnaire / task / reminder */
  type: string
  /** 模块中文名 */
  label: string
  /** 该模块命中总数 */
  total: number
  /** 该模块当前页的命中条目 */
  items: GlobalSearchItemVO[]
}

/** 全局搜索聚合结果 */
export interface GlobalSearchVO {
  /** 本次检索的关键词 */
  keyword: string
  /** 当前检索的模块：all / activity / questionnaire / task / reminder */
  type: string
  /** 当前结果集总条数：全部模式为各模块之和，单模块模式为该模块命中数 */
  total: number
  /** 当前页码 */
  page: number
  /** 每页条数；全部模式下为每个模块的预览条数 */
  size: number
  /** 各模块命中总数，供标签页展示 */
  counts: Record<string, number>
  /** 按业务模块分组的结果 */
  groups: GlobalSearchGroupVO[]
}
