import { useEffect, useMemo } from "react";
import { QrIcon } from "../../../utils/theme-utils";
import { useVerifyFlowSelector } from "../../../redux/features/verification/verification.selector";
import Loader from "../../commons/Loader";
import VpSubmissionResult from "./Result/VpSubmissionResult";
import { useAppDispatch } from "../../../redux/hooks";
import {
  resetVpRequest,
  setSelectCredential,
  showMissingCredentialOptions,
  verificationSubmissionComplete,
  OVP_SESSION_SELECTED_CREDENTIALS_KEY,
} from "../../../redux/features/verify/vpVerificationState";
import { DcqlCredentialQuery, VCShareType, VpSubmissionResultInt, VpSummarisedVerificationResponse } from "../../../types/data-types";
import { closeAlert, raiseAlert } from "../../../redux/features/alerts/alerts.slice";
import { AlertMessages, getWalletErrorAlert } from "../../../utils/config";
import { OpenID4VPVerification } from "@injistack/react-inji-verify-sdk";
import { Button } from "./commons/Button";
import { useTranslation } from "react-i18next";
import {decodeSdJwtToken} from "../../../utils/decodeSdJwt";
import {getDcApiFallbackResponseMode, getResponseMode, getVpClientId, vpVerificationRequest} from "../../../utils/commonUtils";

const DisplayActiveStep = () => {
  const { t } = useTranslation("Verify");
  const isLoading = useVerifyFlowSelector((state) => state.isLoading);
  const sharingType = useVerifyFlowSelector((state) => state.sharingType);
  const isSingleVc = sharingType === VCShareType.SINGLE;
  const selectedCredentials = useVerifyFlowSelector((state) => state.selectedCredentials);
  const originalSelectedCredentials = useVerifyFlowSelector((state) => state.originalSelectedCredentials);
  const verifiedVcs: VpSubmissionResultInt[] = useVerifyFlowSelector((state) => state.verificationSubmissionResult );
  const unverifiedCredentials = useVerifyFlowSelector((state) => state.unVerifiedCredentials );
  const dcqlQuery = useVerifyFlowSelector((state) => state.dcqlQuery);
  const qrSize = globalThis.innerWidth <= 1024 ? 240 : 320;
  const activeScreen = useVerifyFlowSelector((state) => state.activeScreen);
  const showResult = useVerifyFlowSelector((state) => state.isShowResult);
  const flowType = useVerifyFlowSelector((state) => state.flowType);
  const openSelectWallet = useVerifyFlowSelector((state) => state.SelectWalletPanel);
  const selectedWalletBaseUrl = useVerifyFlowSelector((state) => state.selectedWalletBaseUrl);
  // Only show "wrong credential" error when on the result screen. When the user has
  // clicked "Request Missing Credential", selectedCredentials becomes unVerifiedCredentials (1 item),
  // which would otherwise trigger this; we must not show the error in that flow.
  const incorrectCredentialShared =
    selectedCredentials.length === 1 && unverifiedCredentials.length === 1 && isSingleVc && showResult;
  const sdkInstanceKey = useVerifyFlowSelector((state) => state.sdkInstanceKey);
  
  const dispatch = useAppDispatch();

  const handleRequestCredentials = () => {
    dispatch(setSelectCredential());
  };

  const handleMissingCredentials = () => {
    dispatch(showMissingCredentialOptions());
  };

  const handleRestartProcess = () => {
    dispatch(resetVpRequest());
  };

    const handleOnVpProcessed = async (vpResults: { verificationResponse: unknown }[]) => {
        try {
            const summarisedResponse = vpResults
                .map((vpResult) => vpResult.verificationResponse)
                .find(
                    (response) =>
                        typeof response === "object" &&
                        response !== null &&
                        "vcResults" in response &&
                        Array.isArray((response as VpSummarisedVerificationResponse).vcResults)
                ) as VpSummarisedVerificationResponse | undefined;

            if (!summarisedResponse) {
                throw new Error("Expected summarised VP response with vcResults");
            }

            const flattenedResults = await Promise.all(
                summarisedResponse.vcResults.map(async (item) => {
                    const vc =
                        typeof item.vc === "string"
                            ? await decodeSdJwtToken(item.vc)
                            : item.vc;
                    return { vc, vcStatus: item.vcStatus };
                })
            );
            localStorage.removeItem(OVP_SESSION_SELECTED_CREDENTIALS_KEY);
            dispatch(verificationSubmissionComplete({verificationResult: flattenedResults,
                })
            );
        } catch (error: any) {
            handleOnError(error);
        }
    };

  const handleOnQrExpired = () => {
    dispatch(raiseAlert({ ...AlertMessages().sessionExpired, open: true }));
    dispatch(resetVpRequest());
  };

  const handleOnError = (error: any) => {
    dispatch(closeAlert({}));
    dispatch(resetVpRequest());
    const walletAlert = getWalletErrorAlert(error.errorCode);
    const message =
      walletAlert?.message ??
      (error.errorCode
        ? AlertMessages().requestFailedGeneric.message
        : error.message);
    dispatch(raiseAlert({
      title: "Request Failed",
      errorCode: error.errorCode,
      errorReason: error.errorMessage,
      message,
      referenceId: error.transactionId,
      severity: "error",
      open: true,
      autoHideDuration: 120000,
    }));
  };

  const clientId = getVpClientId(isSingleVc, selectedCredentials[0]?.clientIdPrefix);
  // Only the SDK instance for the current flow is rendered, so compute just that mode.
  const requestsMdoc = dcqlQuery?.credentials?.some((c: DcqlCredentialQuery) => c.format === "mso_mdoc") ?? false;
  const responseMode = useMemo(
    () => getResponseMode(clientId, flowType === "sameDevice", selectedWalletBaseUrl, requestsMdoc),
    [clientId, flowType, selectedWalletBaseUrl, requestsMdoc]
  );
  // Keeps the response encrypted when the SDK falls back from dc_api (no browser DC API support).
  const dcApiFallbackResponseMode = useMemo(
    () => (responseMode === "dc_api" ? getDcApiFallbackResponseMode(clientId) : undefined),
    [responseMode, clientId]
  );

  useEffect(() => {

    const searchParams = new URLSearchParams(globalThis.location.search);
    if (searchParams.has("response_code")) return;

    // Auto-trigger SDK only when we're on the ScanQrCode step and NOT in the
    // wallet selection panel. This avoids firing when the user is choosing a wallet.
    if (selectedCredentials.length > 0 && activeScreen === 3 && !openSelectWallet) {
      const timeoutId = setTimeout(() => {
        const triggerElement = document.getElementById("OpenID4VPVerification_trigger");
        if (triggerElement) {
          const event = new MouseEvent("click", { bubbles: true, cancelable: true });
          triggerElement.dispatchEvent(event);
        }
      }, 100); // Delay to ensure the DOM is updated
      return () => clearTimeout(timeoutId);
    }
  }, [selectedCredentials, activeScreen, openSelectWallet]);

  useEffect(() => {
    if (originalSelectedCredentials.length === 0) {
      localStorage.removeItem(OVP_SESSION_SELECTED_CREDENTIALS_KEY);
      return;
    }

    if (activeScreen === 3 || unverifiedCredentials.length > 0) {
      localStorage.setItem(
        OVP_SESSION_SELECTED_CREDENTIALS_KEY,
        JSON.stringify(originalSelectedCredentials)
      );
    }
  }, [activeScreen, originalSelectedCredentials, unverifiedCredentials]);

  if (isLoading) {
    return <Loader className="absolute lg:top-[200px] right-[100px]" />;
  } 
  
  if (incorrectCredentialShared) {
    dispatch(resetVpRequest());
    dispatch(
      raiseAlert({ ...AlertMessages().incorrectCredential, open: true })
    );
    return null;
  }

  if (showResult) {
    return (
      <div className="w-[100vw] lg:w-[50vw] display-flex flex-col items-center justify-center">
        <VpSubmissionResult
          verifiedVcs={verifiedVcs}
          unverifiedCredentials={unverifiedCredentials}
          requestCredentials={handleRequestCredentials}
          requestMissingCredentials={handleMissingCredentials}
          restart={handleRestartProcess}
          isSingleVc={isSingleVc}
        />
      </div>
    );
  } else if (flowType === "crossDevice") {
    return (
      <div className="flex flex-col mt-10 lg:mt-0 pt-0 pb-[100px] lg:py-[42px] px-0 lg:px-[104px] text-center content-center justify-center">
        <div className="xs:col-end-13">
          <div
            className={`relative grid content-center justify-center w-[275px] h-auto lg:w-[360px] aspect-square my-1.5 mx-auto`}
          >
            <div className="flex flex-col items-center">
              <div
                className={`grid bg-${globalThis._env_.DEFAULT_THEME}-lighter-gradient rounded-[12px] w-[300px] lg:w-[350px] aspect-square content-center justify-center`}
              >
                <OpenID4VPVerification
                  key={`${flowType}-${sdkInstanceKey}`}
                  triggerElement={ <QrIcon id="OpenID4VPVerification_trigger" className="w-[78px] lg:w-[100px]" aria-disabled={(dcqlQuery?.credentials?.length ?? 0) === 0 } /> }
                  verifyServiceUrl={globalThis.location.origin + globalThis._env_.VERIFY_SERVICE_API_URL}
                  dcqlQuery={dcqlQuery}
                  onVPProcessed={handleOnVpProcessed}
                  onQrCodeExpired={handleOnQrExpired}
                  onError={handleOnError}
                  qrCodeStyles={{ size: qrSize }}
                  clientId={clientId}
                  responseMode={responseMode}
                  isSameDeviceFlowEnabled={false}
                  vpVerificationRequest={vpVerificationRequest}
                />
              </div>
              <Button	
                id="request-credentials-button"	
                title={t("rqstButton")}	
                className={`w-[300px] mx-auto lg:ml-[76px] mt-10 lg:hidden`}	
                variant="fill"	
                onClick={handleRequestCredentials}	
                disabled={activeScreen === 3 }	
              />
            </div>
          </div>
        </div>
      </div>
    );
  } else if (flowType === "sameDevice") {
    return (
      <div className="flex flex-col mt-10 lg:mt-0 pt-0 pb-[100px] lg:py-[42px] px-0 lg:px-[104px] text-center content-center justify-center">
        <div className="xs:col-end-13">
          <div
            className={`relative grid content-center justify-center w-[275px] h-auto lg:w-[360px] aspect-square my-1.5 mx-auto`}
          >
            <div className="flex flex-col items-center">
              <div
                className={`grid bg-${globalThis._env_.DEFAULT_THEME}-lighter-gradient rounded-[12px] w-[300px] lg:w-[350px] aspect-square content-center justify-center`}
              >
                <OpenID4VPVerification
                  key={`${flowType}-${sdkInstanceKey}`}
                  triggerElement={ <QrIcon id="OpenID4VPVerification_trigger" className="w-[78px] lg:w-[100px]" aria-disabled={(dcqlQuery?.credentials?.length ?? 0) === 0 } /> }
                  verifyServiceUrl={globalThis.location.origin + globalThis._env_.VERIFY_SERVICE_API_URL}
                  dcqlQuery={dcqlQuery}
                  onVPProcessed={handleOnVpProcessed}
                  onQrCodeExpired={handleOnQrExpired}
                  onError={handleOnError}
                  clientId={clientId}
                  responseMode={responseMode}
                  dcApiFallbackResponseMode={dcApiFallbackResponseMode}
                  webWalletBaseUrl={selectedWalletBaseUrl}
                  vpVerificationRequest={vpVerificationRequest}
                />
              </div>
            </div>
          </div>
        </div>
      </div>
    );
  } else {
    return null;
  }
};

export const VpVerification = () => {
  return (
    <div>
      <DisplayActiveStep />
    </div>
  );
};
