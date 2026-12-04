import { QrIcon } from "../utils/theme-utils";
import { UploadQrCode } from "../components/Home/VerificationSection/UploadQrCode";
import { ScanOutline } from "../utils/theme-utils";
import { useTranslation } from "react-i18next";
import {
  goToHomeScreen,
  verificationComplete
} from "../redux/features/verification/verification.slice";
import { raiseAlert } from "../redux/features/alerts/alerts.slice";
import { useAppDispatch } from "../redux/hooks";
import { QRCodeVerification } from "@injistack/react-inji-verify-sdk";
import { getClientId, isVPSubmissionSupported, vcStatusFromVerificationResponse, vcVerificationV2Request,} from "../utils/commonUtils";
import {checkInternetStatus} from "../utils/misc";
import {updateInternetConnectionStatus} from "../redux/features/application-state/application-state.slice";

const uploadErrorTranslationKeys = new Map([
    ["QR_NOT_FOUND", "AlertMessages:qrNotDetected"],
    ["QR_DECODE_FAILED", "AlertMessages:qrDecodeFailed"],
    ["MULTIPLE_QR_FOUND", "AlertMessages:multipleQrFound"],
    // The SDK sends file validation errors without a dedicated error name.
    ["File size not supported. The file size should be between 10 KB and 5 MB.", "AlertMessages:unsupportedFileSize"],
    ["Unsupported file format. Allowed file formats are: png, jpeg, jpg, pdf.", "AlertMessages:unsupportedFileType"],
]);

const defaultUploadErrorMessage = "An unexpected error occurred. Please try again later or contact support if the issue persists.";

export const Upload = () => {
  const { t } = useTranslation("Upload");
  const dispatch = useAppDispatch();
  const triggerElement = (
      <div>
          <div
                className={`grid bg-${window._env_.DEFAULT_THEME}-lighter-gradient rounded-[12px] w-[250px] lg:w-[320px] aspect-square content-center justify-center`}
            ></div>
            <div className="absolute top-[58px] left-[98px] lg:top-[165px] lg:left-[50%] lg:translate-x-[-50%] lg:translate-y-[-50%]">
                <QrIcon className="w-[78px] lg:w-[100px]" />
            </div>
            <UploadQrCode
                className="absolute top-[130px] left-[45px] lg:top-[200px] lg:left-[95px]"
                displayMessage={t("Common:Button.upload")}
            />
        </div>
    );

const handleOnVCProcessed = (data: any[]) => {
        const vc = data[0].vc;
        const verificationResponse = data[0].verificationResponse;
        const vcStatus = vcStatusFromVerificationResponse(verificationResponse);
        dispatch(verificationComplete({verificationResult: {
                    vc,
                    vcStatus,
                    verificationResponse
        }
            })
        );
};

return (
    <div className="flex flex-col pt-0 pb-[100px] lg:py-[42px] px-0 lg:px-[104px] text-center content-center justify-center">
        <div className="xs:col-end-13">
            <div
                className={`relative grid content-center justify-center w-[275px] h-auto lg:w-[360px] aspect-square my-1.5 mx-auto bg-cover`}
                style={{ backgroundImage: `url(${ScanOutline})` }}
            >
                <QRCodeVerification
                    triggerElement={triggerElement}
                    verifyServiceUrl={ window.location.origin + window._env_.VERIFY_SERVICE_API_URL}
                    isEnableScan={false}
                    onVCProcessed={handleOnVCProcessed}
                    uploadButtonId={"upload-qr"}
                    uploadButtonStyle="hidden"
                    onError={async (error: Error | { errorCode?: string; errorMessage?: string }) => {
                        let isOnline = await checkInternetStatus();
                        dispatch(
                            updateInternetConnectionStatus({
                                internetConnectionStatus: isOnline ? "ONLINE" : "OFFLINE",
                            })
                        );
                        if (isOnline) {
                            document.getElementById("trigger-upload")?.click();
                            const message = error instanceof Error ? error.message : error.errorMessage;
                            const translationKey = error instanceof Error
                                ? uploadErrorTranslationKeys.get(error.name) ?? uploadErrorTranslationKeys.get(error.message)
                                : undefined;
                            const defaultMessage = t("AlertMessages:unexpectedError", {
                                defaultValue: defaultUploadErrorMessage,
                            }).trim() || defaultUploadErrorMessage;
                            const translatedMessage = translationKey
                                ? t(translationKey, { defaultValue: message?.trim() ? message : defaultMessage })
                                : undefined;
                            const alertMessage = translatedMessage?.trim() ? translatedMessage : message;
                            dispatch(
                                raiseAlert({
                                    message: alertMessage?.trim() ? alertMessage : defaultMessage,
                                    title: error instanceof Error ? undefined : "Verification Failed",
                                    errorCode: error instanceof Error ? undefined : error.errorCode,
                                    errorReason: error instanceof Error ? undefined : error.errorMessage,
                                    severity: "error",
                                    open: true,
                                })
                            );
                        }
                        dispatch(goToHomeScreen({}));
                    }}
                    clientId={getClientId()}
                    isVPSubmissionSupported={isVPSubmissionSupported()}
                    vcVerificationV2Request ={vcVerificationV2Request}
                />
            </div>
                <div className="grid text-center content-center justify-center pt-2">
                    <p
                        id="file-format-constraints"
                        className="font-normal text-normalTextSize text-uploadDescription w-[280px]"
                    >
                        {t("format")}
                    </p>
                </div>
        </div>
    </div>
  );
};
