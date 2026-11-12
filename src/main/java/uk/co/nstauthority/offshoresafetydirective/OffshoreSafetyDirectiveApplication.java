package uk.co.nstauthority.offshoresafetydirective;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.boot.persistence.autoconfigure.EntityScan;

@SpringBootApplication
@ConfigurationPropertiesScan
@EntityScan({"uk.co.fivium", "uk.co.nstauthority.offshoresafetydirective"})
public class OffshoreSafetyDirectiveApplication {

  public static void main(String[] args) {
    SpringApplication.run(OffshoreSafetyDirectiveApplication.class, args);
  }

}
