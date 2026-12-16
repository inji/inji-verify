Feature: Inji mDL (mdoc) VC verification testing

  @smoke @mdl @verifyMdlUploadPng
  Scenario: Verify upload of valid mDL PNG shows success and mDL fields
    And Verify browser refresh
    And Verify upload QR code step2 label
    And Verify upload QR code step3 label
    And Verify that Upload button visible
    And Upload mDL QR code "mDL_Valid.png"
    And verify tick icon is visible on successful verification
    And verify congratulations message on successful verification
    And Verify mDL namespace "org.iso.18013.5.1" is displayed
    And Verify mDL field "org.iso.18013.5.1.family_name" displays value "Doe"
    And Verify mDL field "org.iso.18013.5.1.given_name" displays value "Jane"
    And Verify mDL field "org.iso.18013.5.1.birth_date" displays value "1990-01-15"
    And Verify mDL field "org.iso.18013.5.1.document_number" displays value "TEST-DL-0000001"

  @smoke @mdl @verifyMdlUploadFormats
  Scenario Outline: Verify upload of valid mDL in <format> format shows success
    And Verify browser refresh
    And Verify that Upload button visible
    And Upload mDL QR code "<file>"
    And verify tick icon is visible on successful verification
    And verify congratulations message on successful verification
    And Verify mDL field "org.iso.18013.5.1.family_name" displays value "Doe"
    Examples:
      | format | file          |
      | JPG    | mDL_Valid.jpg |
      | PDF    | mDL_Valid.pdf |

  @smoke @mdl @verifyMdlAnotherQrCode
  Scenario: Verify another mDL QR code can be uploaded after a successful verification
    And Verify browser refresh
    And Verify that Upload button visible
    And Upload mDL QR code "mDL_Valid.png"
    And verify congratulations message on successful verification
    And Verify verify another qr code button on successful verification
    And Verify click on another qr code button
    And Verify that Upload button visible
    And Upload mDL QR code "mDL_Valid.png"
    And verify congratulations message on successful verification
    And Verify mDL field "org.iso.18013.5.1.family_name" displays value "Doe"

  @smoke @mdl @verifyMdlShapes
  Scenario Outline: Verify upload of valid mDL in <shape> encoding shows success
    And Verify that Upload button visible
    And Upload mDL QR code "<file>"
    And verify congratulations message on successful verification
    And Verify mDL field "org.iso.18013.5.1.family_name" displays value "Doe"
    Examples:
      | shape | file           |
      | B     | mDL_ShapeB.png |
      | C     | mDL_ShapeC.png |

  @smoke @mdl @verifyMdlPortrait
  Scenario: Verify mDL portrait image is displayed
    And Verify browser refresh
    And Verify that Upload button visible
    And Upload mDL QR code "mDL_Valid.png"
    And verify congratulations message on successful verification
    And Verify mDL portrait image is displayed

  @negative @mdl @verifyMdlInvalidCredentials
  Scenario Outline: Verify invalid mDL QR code (<case>) shows invalid credential message
    And Verify browser refresh
    And Verify upload QR code step2 label
    And Verify upload QR code step3 label
    And Verify that Upload button visible
    And Upload mDL QR code "<file>"
    And Verify Error message for invalid QR code
    Examples:
      | case              | file                |
      | tampered element  | mDL_Tampered.png    |
      | bad signature     | mDL_BadSignature.png |
      | not yet valid     | mDL_NotYetValid.png |

  @negative @mdl @verifyMdlExpired
  Scenario: Verify expired mDL shows the expired message
    And Verify browser refresh
    And Verify that Upload button visible
    And Upload mDL QR code "mDL_Expired.png"
    And Verify message for expired QR code

  @negative @mdl @verifyMdlUnreadableQr
  Scenario Outline: Verify unreadable mDL QR (<case>) shows the small or blur alert
    And Verify browser refresh
    And Verify that Upload button visible
    And Upload mDL QR code "<file>"
    And Verify small or blur alert message
    Examples:
      | case    | file           |
      | blurred | mDL_Blur.png   |
      | half    | mDL_Half.png   |

  @negative @mdl @verifyMdlNonMdocQr
  Scenario: Verify a non-mdoc invalid QR is rejected on the mDL flow
    And Verify browser refresh
    And Verify that Upload button visible
    And Upload mDL QR code "Invalid.png"
    And Verify Error message for invalid QR code