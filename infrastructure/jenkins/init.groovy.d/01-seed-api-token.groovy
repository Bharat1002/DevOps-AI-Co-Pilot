import jenkins.model.Jenkins
import hudson.model.User
import jenkins.security.ApiTokenProperty

def adminUser = System.getenv('JENKINS_ADMIN_USER') ?: 'admin'
def tokenFile = new File('/var/jenkins_home/copilot-service-token')

if (!tokenFile.exists()) {
    def user = User.getById(adminUser, false)
    if (user != null) {
        def prop = user.getProperty(ApiTokenProperty.class)
        if (prop == null) {
            prop = new ApiTokenProperty()
            user.addProperty(prop)
        }
        def generated = prop.tokenStore.generateNewToken('copilot-control-plane')
        user.save()
        tokenFile.text = generated.plainValue
        println("[copilot-init] Generated Jenkins API token for user '${adminUser}' at ${tokenFile.absolutePath}")
    }
} else {
    println("[copilot-init] Reusing existing Jenkins API token at ${tokenFile.absolutePath}")
}
