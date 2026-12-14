# 支付宝沙箱联调

支付服务见 [AlipaySandboxPaymentService](../smartscript-trade/src/main/java/com/smartscript/platform/trade/service/AlipaySandboxPaymentService.java)。仅在隔离测试环境使用沙箱钱包。

1. 按[后端初始化说明](../README.md)准备测试库。默认识别以 `_sandbox` 结尾的库名，其他测试库需通过 `APP_ALIPAY_SANDBOX_ALLOWED_DATABASES` 精确指定。不要加入正式库。
2. 设置 `APP_ALIPAY_SANDBOX_ENABLED=true`、`APP_ALIPAY_SANDBOX_APP_ID`、`APP_ALIPAY_SANDBOX_PRIVATE_KEY` 和 `APP_ALIPAY_SANDBOX_PUBLIC_KEY`。使用沙箱应用私钥和支付宝公钥，保存在部署环境中。
3. 自动通知需设置 `APP_ALIPAY_SANDBOX_NOTIFY_URL` 并确认回调可达。用测试订单发起支付，核对扫码结果、服务端查询结果和订单状态。内网环境需单独验证通知链路。
4. 订单、推广和版权登记的 `direct-pay` 接口会改变业务状态，不能用来证明沙箱网关支付成功。任务发布和接单流程不再使用旧的托管、押金直通接口。
