import React, { useEffect, useState } from "react";
import { AnyVc } from "../../../../types/data-types";
import { claimsInitialization } from "../../../../utils/config";
import { getDetailsOrder } from "../../../../utils/commonUtils";
import Loader from "../../../commons/Loader";
import VcDetailsGrid from "./VcDetailsGrid";

export default function ConfiguredVcDetailsGrid({ vc, currentLanguage }: Readonly<{
  vc: AnyVc;
  currentLanguage: string;
}>) {
  const [ready, setReady] = useState(false);

  useEffect(() => {
    let active = true;
    // Share the existing request rather than fetching configuration for every card.
    void claimsInitialization.then(() => {
      if (active) setReady(true);
    });
    return () => { active = false; };
  }, []);

  if (!ready) return <Loader />;

  return <VcDetailsGrid orderedDetails={getDetailsOrder(vc, currentLanguage)} vc={vc} />;
}
